package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 每日催缴扫描 TaskHandler（M7-2，复用 workflow_task）。
 *
 * <p>扫描条件：CONFIRMED_UNPAID / PARTIALLY_PAID、unpaidAmount &gt; 0、dueDate &lt; 今天。
 * 节点：DAY_1/7/15 发送温和提醒；DAY_30 创建 DRAFT_LETTER 并触发审批。
 * 每次执行后登记下一次 09:00 Asia/Shanghai 任务。</p>
 */
@Component
public class CollectionDailyScanServiceImpl implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(CollectionDailyScanServiceImpl.class);
    public static final String TASK_TYPE = "collection_daily_scan";
    private static final int LETTER_STAGE = 30;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final CollectionBillingQueryService billingQuery;
    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionNotificationPort notificationPort;
    private final TaskEnqueueService taskEnqueue;
    private final ApprovalRequestService approvalRequestService;

    public CollectionDailyScanServiceImpl(
            CollectionBillingQueryService billingQuery,
            CollectionTaskRepository taskRepository,
            CollectionReminderRepository reminderRepository,
            ServiceDisputeRepository disputeRepository,
            CollectionNotificationPort notificationPort,
            TaskEnqueueService taskEnqueue,
            ApprovalRequestService approvalRequestService) {
        this.billingQuery = billingQuery;
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.disputeRepository = disputeRepository;
        this.notificationPort = notificationPort;
        this.taskEnqueue = taskEnqueue;
        this.approvalRequestService = approvalRequestService;
    }

    @Override
    public String type() {
        return TASK_TYPE;
    }

    @Override
    @Transactional
    public void handle(String payloadJson) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            log.warn("每日扫描无租户上下文，跳过");
            return;
        }

        UUID tenantId = ctx.tenantId();
        UUID communityId = ctx.communityId();
        LocalDate today = LocalDate.now(SHANGHAI);

        List<CollectionBillingQueryService.UnpaidBillInfo> unpaidBills =
                billingQuery.findUnpaidBills(tenantId, communityId);
        log.info("扫描到 {} 笔未缴账单 tenantId={}", unpaidBills.size(), tenantId);

        for (CollectionBillingQueryService.UnpaidBillInfo bill : unpaidBills) {
            if (bill.dueDate() == null || !bill.dueDate().isBefore(today)) {
                continue;
            }

            int arrearsDays = (int) java.time.temporal.ChronoUnit.DAYS.between(bill.dueDate(), today);
            CollectionTask task = findOrCreateTask(tenantId, communityId, bill);
            if (task == null) {
                continue;
            }

            if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
                continue;
            }

            // 检查是否有 OPEN 争议
            if (disputeRepository.findOpenByUnitId(tenantId, task.getUnitId()).isPresent()) {
                continue;
            }

            processReminderNodes(tenantId, communityId, task, arrearsDays, bill);
        }

        scheduleNextScan(tenantId, communityId, today);
    }

    private CollectionTask findOrCreateTask(UUID tenantId, UUID communityId,
            CollectionBillingQueryService.UnpaidBillInfo bill) {
        var existing = taskRepository.findActiveByBillId(tenantId, bill.billId());
        if (existing.isPresent()) {
            return existing.get();
        }

        // 无关联业主时跳过该账单，不创建催缴任务
        if (bill.ownerAccountId() == null) {
            log.warn("账单无关联业主，跳过催缴 billId={}", bill.billId());
            return null;
        }

        CollectionTask task = new CollectionTask();
        task.setId(UUID.randomUUID());
        task.setTenantId(tenantId);
        task.setCommunityId(communityId);
        task.setBillId(bill.billId());
        task.setUnitId(bill.unitId());
        task.setOwnerAccountId(bill.ownerAccountId());
        task.setStatus(CollectionTask.STATUS_ACTIVE);
        task.setCurrentStage(0);
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(Instant.now());
        taskRepository.insert(task);
        log.info("创建催缴任务 taskId={} billId={}", task.getId(), bill.billId());
        return task;
    }

    private void processReminderNodes(UUID tenantId, UUID communityId,
            CollectionTask task, int arrearsDays,
            CollectionBillingQueryService.UnpaidBillInfo bill) {
        // 仅处理最高适用节点（降序），每天最多推进一个阶段
        int[] stages = {LETTER_STAGE, 15, 7, 1};
        for (int stage : stages) {
            if (arrearsDays < stage || task.getCurrentStage() >= stage) {
                continue;
            }

            String businessKey = "collection_reminder:" + tenantId + ":" + bill.billId()
                    + ":D" + stage + ":" + bill.dueDate().plusDays(stage);
            var existing = reminderRepository.findByBusinessKey(tenantId, businessKey);

            if (existing.isPresent()) {
                CollectionReminder prev = existing.get();
                if (CollectionReminder.STATUS_SENT.equals(prev.getStatus())) {
                    // 已成功发送，推进阶段
                    task.setCurrentStage(stage);
                    task.setUpdatedAt(Instant.now());
                    taskRepository.update(task);
                }
                // FAILED 的提醒在当前扫描不重试，下次扫描自然重试
                return;
            }

            // DAY_30：创建 DRAFT_LETTER 并触发审批（不直接发送）
            if (stage == LETTER_STAGE) {
                String content = buildLetterContent(bill);
                CollectionReminder reminder = new CollectionReminder();
                reminder.setId(UUID.randomUUID());
                reminder.setTenantId(tenantId);
                reminder.setCommunityId(communityId);
                reminder.setTaskId(task.getId());
                reminder.setStage(stage);
                reminder.setTemplateId("COLLECTION_LETTER_V1");
                reminder.setContent(content);
                reminder.setChannel("OWNER_WEB");
                reminder.setBusinessKey(businessKey);
                reminder.setStatus(CollectionReminder.STATUS_DRAFT_LETTER);
                reminder.setCreatedAt(Instant.now());
                reminderRepository.insert(reminder);

                // 触发催缴函发送审批
                try {
                    approvalRequestService.createCollectionLetterSend(
                            tenantId, communityId,
                            task.getId(), task.getVersion(),
                            "催缴函草稿 billId=" + bill.billId(),
                            null, null);
                } catch (Exception ex) {
                    log.warn("催缴函审批创建失败 taskId={}: {}", task.getId(), ex.getMessage());
                }

                task.setCurrentStage(stage);
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
                log.info("DAY_30 催缴函草稿已创建 taskId={} reminderId={}", task.getId(), reminder.getId());
                return;
            }

            // DAY_1/7/15：发送温和提醒
            String templateId = "COL_REMIND_V1_D" + stage;
            String content = buildReminderContent(stage, bill);

            CollectionReminder reminder = new CollectionReminder();
            reminder.setId(UUID.randomUUID());
            reminder.setTenantId(tenantId);
            reminder.setCommunityId(communityId);
            reminder.setTaskId(task.getId());
            reminder.setStage(stage);
            reminder.setTemplateId(templateId);
            reminder.setContent(content);
            reminder.setChannel("OWNER_WEB");
            reminder.setBusinessKey(businessKey);
            reminder.setCreatedAt(Instant.now());

            try {
                notificationPort.sendOwnerReminder(tenantId, communityId,
                        task.getOwnerAccountId(), task.getUnitId(), content, businessKey);
                reminder.setStatus(CollectionReminder.STATUS_SENT);
                reminder.setSentAt(Instant.now());
            } catch (Exception ex) {
                log.warn("催缴通知发送失败 businessKey={}: {}", businessKey, ex.getMessage());
                reminder.setStatus(CollectionReminder.STATUS_FAILED);
                reminder.setSkipReason("发送失败: " + ex.getMessage());
            }
            reminderRepository.insert(reminder);

            if (CollectionReminder.STATUS_SENT.equals(reminder.getStatus())) {
                task.setCurrentStage(stage);
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
                log.info("发送催缴提醒 taskId={} stage=D{} reminderId={}", task.getId(), stage, reminder.getId());
            } else {
                log.info("催缴提醒发送失败，不推进阶段 taskId={} stage=D{}", task.getId(), stage);
            }
            return;
        }
    }

    private String buildReminderContent(int stage, CollectionBillingQueryService.UnpaidBillInfo bill) {
        String feeName = "PROPERTY_FEE".equals(bill.feeType()) ? "物业费" : "停车费";
        return switch (stage) {
            case 1 -> String.format("尊敬的业主，您有一笔%s已逾期1天，金额%s元，请及时缴纳。",
                    feeName, bill.unpaidAmount());
            case 7 -> String.format("尊敬的业主，您有一笔%s已逾期7天，金额%s元。请尽快缴纳。",
                    feeName, bill.unpaidAmount());
            case 15 -> String.format("尊敬的业主，您有一笔%s已逾期15天，金额%s元。欢迎与物业服务中心沟通协商。",
                    feeName, bill.unpaidAmount());
            default -> "";
        };
    }

    private String buildLetterContent(CollectionBillingQueryService.UnpaidBillInfo bill) {
        String feeName = "PROPERTY_FEE".equals(bill.feeType()) ? "物业费" : "停车费";
        return String.format("正式催缴通知：您有一笔%s已逾期超过30天，金额%s元，请尽快与物业服务中心联系处理。",
                feeName, bill.unpaidAmount());
    }

    private void scheduleNextScan(UUID tenantId, UUID communityId, LocalDate today) {
        try {
            ZonedDateTime nextShanghai = today.plusDays(1).atTime(9, 0).atZone(SHANGHAI);
            Instant nextAvailable = nextShanghai.toInstant();
            // 附加日期使 businessKey 每天不同，避免唯一约束冲突
            String businessKey = TASK_TYPE + ":" + tenantId + ":" + communityId + ":" + today.plusDays(1);
            String payload = "{\"tenantId\":\"" + tenantId + "\",\"communityId\":\"" + communityId + "\"}";
            taskEnqueue.enqueueAt(TASK_TYPE, payload, businessKey, nextAvailable);
            log.info("登记下一次每日扫描 tenantId={} nextAvailable={}", tenantId, nextAvailable);
        } catch (Exception ex) {
            log.debug("登记下一次扫描失败: {}", ex.getMessage());
        }
    }
}
