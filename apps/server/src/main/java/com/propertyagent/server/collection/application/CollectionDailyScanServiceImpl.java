package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.api.CollectionReminderCommandService;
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
import org.springframework.context.annotation.Lazy;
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
 * <p>先将已过承诺日期且仍未缴费的承诺转为 DUE 并创建跟进 WorkItem；再扫描
 * CONFIRMED_UNPAID / PARTIALLY_PAID、unpaidAmount &gt; 0、dueDate &lt; 今天的账单。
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
    private final CollectionReminderCommandService reminderCommandService;
    private final PaymentPromiseApplicationService paymentPromiseService;
    private final TaskEnqueueService taskEnqueue;
    private final CollectionDailyScanServiceImpl self;
    private final CollectionUnitLockService unitLockService;

    public CollectionDailyScanServiceImpl(
            CollectionBillingQueryService billingQuery,
            CollectionTaskRepository taskRepository,
            CollectionReminderRepository reminderRepository,
            ServiceDisputeRepository disputeRepository,
            CollectionReminderCommandService reminderCommandService,
            PaymentPromiseApplicationService paymentPromiseService,
            TaskEnqueueService taskEnqueue,
            @Lazy CollectionDailyScanServiceImpl self,
            CollectionUnitLockService unitLockService) {
        this.billingQuery = billingQuery;
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.disputeRepository = disputeRepository;
        this.reminderCommandService = reminderCommandService;
        this.paymentPromiseService = paymentPromiseService;
        this.taskEnqueue = taskEnqueue;
        this.self = self;
        this.unitLockService = unitLockService;
    }

    @Override
    public String type() {
        return TASK_TYPE;
    }

    @Override
    public void handle(String payloadJson) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            log.warn("每日扫描无租户上下文，跳过");
            return;
        }

        UUID tenantId = ctx.tenantId();
        UUID communityId = ctx.communityId();
        LocalDate today = LocalDate.now(SHANGHAI);

        // 到期承诺转换失败时让当前 WorkflowTask 失败并重试，避免静默漏跟进。
        paymentPromiseService.transitionDuePromises();

        List<CollectionBillingQueryService.BillInfo> unpaidBills =
                billingQuery.findUnpaidBills(tenantId, communityId);
        log.info("扫描到 {} 笔未缴账单 tenantId={}", unpaidBills.size(), tenantId);

        int successCount = 0;
        int failCount = 0;

        for (CollectionBillingQueryService.BillInfo bill : unpaidBills) {
            if (bill.dueDate() == null || !bill.dueDate().isBefore(today)) {
                continue;
            }

            try {
                self.processBillReminderInNewTransaction(tenantId, communityId, bill, today);
                successCount++;
            } catch (Exception ex) {
                failCount++;
                log.error("账单 {} 处理失败，跳过继续处理下一笔: {}", bill.billId(), ex.getMessage(), ex);
            }
        }

        log.info("每日扫描完成 tenantId={} success={} fail={}", tenantId, successCount, failCount);

        // 下一次扫描登记在独立事务中，失败不影响已处理账单
        try {
            self.scheduleNextScanInNewTransaction(tenantId, communityId, today);
        } catch (Exception ex) {
            log.error("登记下一次扫描失败，扫描链可能中断 tenantId={}: {}", tenantId, ex.getMessage(), ex);
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void processBillReminderInNewTransaction(UUID tenantId, UUID communityId,
            CollectionBillingQueryService.BillInfo bill, LocalDate today) {
        unitLockService.lock(tenantId, bill.unitId());
        int arrearsDays = (int) java.time.temporal.ChronoUnit.DAYS.between(bill.dueDate(), today);
        if (disputeRepository.findOpenByUnitId(tenantId, bill.unitId()).isPresent()) {
            taskRepository.pauseAllByUnitId(tenantId, bill.unitId(), "DISPUTE");
            return;
        }
        CollectionTask task = findOrCreateTask(tenantId, communityId, bill);
        if (task == null) {
            return;
        }

        if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
            return;
        }

        // 检查是否有 OPEN 争议
        if (disputeRepository.findOpenByUnitId(tenantId, task.getUnitId()).isPresent()) {
            taskRepository.pauseAllByUnitId(tenantId, task.getUnitId(), "DISPUTE");
            return;
        }

        processReminderNodes(tenantId, communityId, task, arrearsDays, bill);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void scheduleNextScanInNewTransaction(UUID tenantId, UUID communityId, LocalDate today) {
        scheduleNextScan(tenantId, communityId, today);
    }

    private CollectionTask findOrCreateTask(UUID tenantId, UUID communityId,
            CollectionBillingQueryService.BillInfo bill) {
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
        task.setSource(CollectionTask.SOURCE_SCAN);
        task.setCurrentStage(0);
        task.setVersion(1L);
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(Instant.now());
        taskRepository.insert(task);
        log.info("创建催缴任务 taskId={} billId={}", task.getId(), bill.billId());
        return task;
    }

    private void processReminderNodes(UUID tenantId, UUID communityId,
            CollectionTask task, int arrearsDays,
            CollectionBillingQueryService.BillInfo bill) {
        // 仅处理最高适用节点（降序），每天最多推进一个阶段
        int[] stages = {LETTER_STAGE, 15, 7, 1};
        for (int stage : stages) {
            if (arrearsDays < stage || task.getCurrentStage() >= stage) {
                continue;
            }

            String businessKey = "collection_reminder:" + tenantId + ":" + bill.billId()
                    + ":D" + stage + ":" + bill.dueDate().plusDays(stage);

            // 检查已有 reminder 状态（SENT → 推进阶段，其他 → 继续处理）
            var existing = reminderRepository.findByBusinessKey(tenantId, businessKey);
            if (existing.isPresent()) {
                CollectionReminder prev = existing.get();
                if (CollectionReminder.STATUS_SENT.equals(prev.getStatus())) {
                    task.setCurrentStage(stage);
                    task.setUpdatedAt(Instant.now());
                    taskRepository.update(task);
                    return;
                }
                if (CollectionReminder.STATUS_SKIPPED.equals(prev.getStatus())) {
                    task.setCurrentStage(stage);
                    task.setUpdatedAt(Instant.now());
                    taskRepository.update(task);
                    log.info("提醒已人工跳过，推进催缴阶段 taskId={} stage=D{}", task.getId(), stage);
                    return;
                }
                // SENDING/DRAFT_LETTER：进行中，跳过
                if (CollectionReminder.STATUS_SENDING.equals(prev.getStatus())
                        || CollectionReminder.STATUS_DRAFT_LETTER.equals(prev.getStatus())) {
                    return;
                }
                // PENDING/FAILED/RETRY：继续 fall-through 到 prepare + claimAndSend
            }

            if (stage == LETTER_STAGE) {
                // DAY_30：通过公共服务创建草稿并触发审批
                try {
                    reminderCommandService.createLetterDraftAndApprove(
                            tenantId, communityId,
                            task.getId(), task.getVersion(),
                            stage, "COLLECTION_LETTER_V1",
                            buildLetterContent(bill), businessKey,
                            "催缴函草稿 billId=" + bill.billId());
                    task.setCurrentStage(stage);
                    task.setUpdatedAt(Instant.now());
                    taskRepository.update(task);
                    log.info("DAY_30 催缴函草稿已创建 taskId={}", task.getId());
                } catch (Exception ex) {
                    log.error("DAY_30 催缴函审批创建失败，不推进阶段 taskId={}: {}", task.getId(), ex.getMessage());
                }
                return;
            }

            // DAY_1/7/15：通过公共服务 prepare + claimAndSend
            String templateId = "COL_REMIND_V1_D" + stage;
            String content = buildReminderContent(stage, bill);

            UUID reminderId = reminderCommandService.prepareReminder(
                    tenantId, communityId,
                    task.getId(), stage,
                    templateId, content,
                    "OWNER_WEB", businessKey);

            UUID messageId = reminderCommandService.claimAndSend(
                    tenantId, communityId,
                    reminderId,
                    task.getOwnerAccountId(), task.getUnitId());

            if (messageId != null) {
                task.setCurrentStage(stage);
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
                log.info("发送催缴提醒 taskId={} stage=D{} reminderId={}", task.getId(), stage, reminderId);
            } else {
                log.info("催缴提醒发送失败或已被 claim taskId={} stage=D{}", task.getId(), stage);
            }
            return;
        }
    }

    private String buildReminderContent(int stage, CollectionBillingQueryService.BillInfo bill) {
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

    private String buildLetterContent(CollectionBillingQueryService.BillInfo bill) {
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
            log.error("登记下一次扫描失败，扫描链可能中断 tenantId={}: {}", tenantId, ex.getMessage(), ex);
            throw new RuntimeException("登记下一次扫描失败", ex);
        }
    }
}
