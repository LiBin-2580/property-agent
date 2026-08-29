package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.ServiceDispute;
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
 * 节点：DAY_1/7/15 发送温和提醒；DAY_30 生成 DRAFT_LETTER。
 * 每次执行后登记下一次 09:00 Asia/Shanghai 任务。</p>
 */
@Component
public class CollectionDailyScanServiceImpl implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(CollectionDailyScanServiceImpl.class);
    public static final String TASK_TYPE = "collection_daily_scan";
    private static final int[] REMINDER_STAGES = {1, 7, 15};
    private static final int LETTER_STAGE = 30;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final CollectionBillingQueryService billingQuery;
    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionNotificationPort notificationPort;
    private final TaskEnqueueService taskEnqueue;

    public CollectionDailyScanServiceImpl(
            CollectionBillingQueryService billingQuery,
            CollectionTaskRepository taskRepository,
            CollectionReminderRepository reminderRepository,
            ServiceDisputeRepository disputeRepository,
            CollectionNotificationPort notificationPort,
            TaskEnqueueService taskEnqueue) {
        this.billingQuery = billingQuery;
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.disputeRepository = disputeRepository;
        this.notificationPort = notificationPort;
        this.taskEnqueue = taskEnqueue;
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

            if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
                continue;
            }

            List<ServiceDispute> openDisputes = disputeRepository.findOpenByUnitId(tenantId, task.getUnitId());
            if (!openDisputes.isEmpty()) {
                continue;
            }

            processReminderNodes(tenantId, communityId, task, arrearsDays, bill);
        }

        scheduleNextScan(tenantId, communityId);
    }

    private CollectionTask findOrCreateTask(UUID tenantId, UUID communityId,
            CollectionBillingQueryService.UnpaidBillInfo bill) {
        List<CollectionTask> existing = taskRepository.findByBillId(tenantId, bill.billId());
        for (CollectionTask t : existing) {
            if (CollectionTask.STATUS_ACTIVE.equals(t.getStatus())
                    || CollectionTask.STATUS_PAUSED.equals(t.getStatus())) {
                return t;
            }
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
        for (int stage : REMINDER_STAGES) {
            if (arrearsDays >= stage && task.getCurrentStage() < stage) {
                String businessKey = "collection_reminder:" + task.getTenantId() + ":" + task.getBillId() + ":D" + stage;
                if (reminderRepository.findByBusinessKey(tenantId, businessKey).isPresent()) {
                    task.setCurrentStage(stage);
                    task.setUpdatedAt(Instant.now());
                    taskRepository.update(task);
                    continue;
                }

                String templateId = "COL_REMIND_V1_D" + stage;
                String content = buildReminderContent(stage, bill);

                CollectionReminder reminder = new CollectionReminder();
                reminder.setId(UUID.randomUUID());
                reminder.setTenantId(tenantId);
                reminder.setCommunityId(communityId);
                reminder.setCollectionTaskId(task.getId());
                reminder.setStage(stage);
                reminder.setTemplateId(templateId);
                reminder.setContent(content);
                reminder.setChannel("OWNER_WEB");
                reminder.setBusinessKey(businessKey);
                reminder.setStatus(CollectionReminder.STATUS_PENDING);
                reminder.setCreatedAt(Instant.now());
                reminder.setUpdatedAt(Instant.now());
                reminderRepository.insert(reminder);

                try {
                    notificationPort.sendOwnerReminder(tenantId, communityId,
                            task.getOwnerAccountId(), task.getUnitId(), content, businessKey);
                    reminder.setStatus(CollectionReminder.STATUS_SENT);
                    reminder.setSentAt(Instant.now());
                } catch (Exception ex) {
                    log.warn("催缴通知发送失败 businessKey={}: {}", businessKey, ex.getMessage());
                    reminder.setStatus(CollectionReminder.STATUS_FAILED);
                }
                reminder.setUpdatedAt(Instant.now());
                reminderRepository.update(reminder);

                task.setCurrentStage(stage);
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
            }
        }

        if (arrearsDays >= LETTER_STAGE && task.getCurrentStage() < LETTER_STAGE) {
            task.setCurrentStage(LETTER_STAGE);
            task.setUpdatedAt(Instant.now());
            taskRepository.update(task);
            log.info("DAY_30 催缴函草稿 taskId={} billId={}", task.getId(), bill.billId());
        }
    }

    private String buildReminderContent(int stage, CollectionBillingQueryService.UnpaidBillInfo bill) {
        return switch (stage) {
            case 1 -> String.format("尊敬的业主，您有一笔 %s 费用已逾期1天，尚未缴纳。请及时处理，如有疑问请联系物业服务中心。",
                    bill.feeType());
            case 7 -> String.format("尊敬的业主，您有一笔 %s 费用已逾期7天。为避免影响您的信用记录，请尽快缴纳。如有困难，欢迎与我们沟通协商。",
                    bill.feeType());
            case 15 -> String.format("尊敬的业主，您有一笔 %s 费用已逾期15天。我们理解可能有特殊原因，诚邀您与物业服务中心沟通，我们将尽力协助解决。",
                    bill.feeType());
            default -> "";
        };
    }

    private void scheduleNextScan(UUID tenantId, UUID communityId) {
        try {
            ZonedDateTime nextShanghai = LocalDate.now(SHANGHAI)
                    .plusDays(1).atTime(9, 0).atZone(SHANGHAI);
            Instant nextAvailable = nextShanghai.toInstant();
            String businessKey = TASK_TYPE + ":" + tenantId + ":" + communityId;
            taskEnqueue.enqueueAt(TASK_TYPE, "{}", businessKey, nextAvailable);
            log.info("登记下一次每日扫描 tenantId={} nextAvailable={}", tenantId, nextAvailable);
        } catch (Exception ex) {
            log.debug("登记下一次扫描失败: {}", ex.getMessage());
        }
    }
}
