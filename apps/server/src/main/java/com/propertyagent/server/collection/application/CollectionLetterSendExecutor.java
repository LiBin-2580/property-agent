package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * COLLECTION_LETTER_SEND 审批执行器（M7-5）。
 *
 * <p>校验 DRAFT_LETTER 存在 + 未暂停 + 仍欠费 → 写入业主消息成功后更新为 SENT。</p>
 *
 * <p>27.d-S1 并发收口：审批通过时账单可能正被缴费登记、冲销或账单状态变更并发修改。
 * 发送资格必须在最终发送所在事务内持锁重校验，锁顺序与批量 Worker 一致：
 * bill FOR UPDATE → collection unit advisory lock → collection_task FOR UPDATE
 * → （AUTO_CREATE 时）owner/binding/notice/conversation 锁。支付与冲销先锁 bill，
 * 因此本执行器不会与其形成锁顺序反转；缴费/冲销先提交时，本执行器读到最新状态并拒绝。</p>
 */
@Component
public class CollectionLetterSendExecutor implements ApprovalActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(CollectionLetterSendExecutor.class);
    private static final Set<String> COLLECTIBLE_STATUSES = Set.of(
            "CONFIRMED_UNPAID", "PARTIALLY_PAID");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final CollectionBillingQueryService billingQuery;
    private final CollectionNotificationPort notificationPort;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionUnitLockService unitLockService;
    private final CollectionReminderTemplates templates;
    private final ApprovalRequestService approvals;

    public CollectionLetterSendExecutor(CollectionTaskRepository taskRepository,
                                         CollectionReminderRepository reminderRepository,
                                         CollectionBillingQueryService billingQuery,
                                         CollectionNotificationPort notificationPort,
                                         ServiceDisputeRepository disputeRepository,
                                         CollectionUnitLockService unitLockService,
                                         CollectionReminderTemplates templates,
                                         ApprovalRequestService approvals) {
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.billingQuery = billingQuery;
        this.notificationPort = notificationPort;
        this.disputeRepository = disputeRepository;
        this.unitLockService = unitLockService;
        this.templates = templates;
        this.approvals = approvals;
    }

    /**
     * 草稿节点按 bill+stage businessKey 防重；旧任务终态后重建任务时，节点可能仍属于旧任务。
     * 先按当前任务精确查找，找不到再回落到同一节点 businessKey。
     */
    private Optional<CollectionReminder> findDraftReminder(UUID tenantId, UUID taskId,
            CollectionBillingQueryService.BillInfo billInfo) {
        Optional<CollectionReminder> direct = reminderRepository.findByTaskIdAndStage(tenantId, taskId, 30)
                .filter(r -> CollectionReminder.STATUS_DRAFT_LETTER.equals(r.getStatus()));
        if (direct.isPresent() || billInfo == null) return direct;
        return reminderRepository.findByBusinessKey(tenantId, templates.businessKey(tenantId, billInfo, 30))
                .filter(r -> CollectionReminder.STATUS_DRAFT_LETTER.equals(r.getStatus()));
    }

    @Override
    public String actionType() {
        return "COLLECTION_LETTER_SEND";
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(propagation = Propagation.MANDATORY)
    public void validate(ApprovalActionContext context) {
        lockAndValidate(context);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void execute(ApprovalActionContext context) {
        log.info("执行催缴函发送 taskId={} actorId={}", context.targetId(), context.actorId());

        Validated validated = lockAndValidate(context);
        CollectionTask task = validated.task();
        CollectionReminder draftReminder = validated.reminder();

        // 发送通知；只有拿到已写入的站内消息 ID 才能标记 SENT。
        // 27.d-S1：仅 STAFF 发起且批次项 approval_id 匹配的审批允许创建系统通知专用会话；
        // 扫描/系统来源保持只复用既有会话的旧语义。
        boolean batchSourced = validated.batchSourced();
        UUID messageId;
        if (batchSourced) {
            CollectionNotificationPort.Delivery delivery;
            try {
                delivery = notificationPort.sendCollectionNotification(
                        context.tenantId(), context.communityId(), task.getOwnerAccountId(), task.getUnitId(),
                        draftReminder.getContent(), draftReminder.getBusinessKey(),
                        com.propertyagent.server.customerservice.api.SystemNotificationOrigin
                                .letterApproval(context.approvalRequestId()));
            } catch (BusinessException businessFailure) {
                throw businessFailure;
            } catch (Exception ex) {
                log.warn("催缴函系统通知发送失败 taskId={} errorType={}", context.targetId(),
                        ex.getClass().getSimpleName());
                throw new BusinessException("SEND_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                        "催缴函发送失败");
            }
            if (delivery.messageId() == null) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "业主会话存在待人工处理的消息，请先处理后再审批");
            }
            messageId = delivery.messageId();
        } else {
            try {
                messageId = notificationPort.sendOwnerReminder(
                        context.tenantId(), context.communityId(),
                        task.getOwnerAccountId(), task.getUnitId(),
                        draftReminder.getContent(), draftReminder.getBusinessKey());
            } catch (Exception ex) {
                log.warn("催缴函发送失败 taskId={}: {}", context.targetId(), ex.getMessage());
                throw new BusinessException("SEND_FAILED", HttpStatus.INTERNAL_SERVER_ERROR, "催缴函发送失败: " + ex.getMessage());
            }
        }
        if (messageId == null) {
            throw new BusinessException("SEND_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "催缴函发送失败: 未创建业主消息");
        }

        // 更新 DRAFT_LETTER 为 SENT
        draftReminder.setStatus(CollectionReminder.STATUS_SENT);
        draftReminder.setSentAt(Instant.now());
        draftReminder.setUpdatedAt(Instant.now());
        if (reminderRepository.update(draftReminder) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴函草稿状态已变化");
        }

        log.info("催缴函已发送 taskId={} reminderId={}", context.targetId(), draftReminder.getId());
    }

    /**
     * 在最终发送事务内持锁重校验全部发送资格。
     *
     * <p>先读任务快照拿到 billId（无锁），再按批量 Worker 的固定顺序加锁：账单行锁 →
     * collection unit advisory → 任务行锁。锁一直持有到消息写入与提醒状态更新提交。</p>
     */
    private Validated lockAndValidate(ApprovalActionContext context) {
        UUID tenantId = context.tenantId();
        UUID communityId = context.communityId();
        CollectionTask snapshot = taskRepository.findById(tenantId, context.targetId())
                .filter(value -> communityId.equals(value.getCommunityId()))
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));

        CollectionBillingQueryService.BillInfo billInfo = billingQuery
                .findBillForCollectionForUpdate(tenantId, communityId, snapshot.getBillId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "账单不存在或已删除，无需发送催缴函"));
        unitLockService.lock(tenantId, snapshot.getUnitId());
        CollectionTask task = taskRepository.lockByIdInCommunity(tenantId, communityId, context.targetId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));

        if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不在 ACTIVE 状态");
        }
        if (task.getVersion() != context.targetVersion()) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "催缴任务版本已变化");
        }
        if (!task.getUnitId().equals(billInfo.unitId())
                || !task.getOwnerAccountId().equals(billInfo.ownerAccountId())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "账单与催缴任务的房屋或业主不一致");
        }
        if (billInfo.unpaidAmount() == null || billInfo.unpaidAmount().signum() <= 0
                || !COLLECTIBLE_STATUSES.contains(billInfo.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "账单已缴清、已冲销或状态不允许催缴");
        }
        if (disputeRepository.findOpenByUnitId(tenantId, task.getUnitId()).isPresent()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "该房屋存在未关闭争议，催缴函不可发送");
        }

        CollectionReminder draftReminder = findDraftReminder(tenantId, context.targetId(), billInfo)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "催缴函草稿不存在或状态不正确"));

        // 仅 27.d 批量来源的 D30 草稿由标准模板生成；审批创建后账单可能部分缴清或账期变化，
        // 持锁后确认仍处于 D30 节点且草稿文案与当前账单一致。扫描来源保持既有语义，不扩大变更。
        boolean batchSourced = approvals.findCollectionLetterRequester(tenantId, communityId,
                        context.approvalRequestId())
                .filter(type -> type == ApprovalRequestService.RequesterType.STAFF)
                .isPresent()
                && reminderRepository.findBatchItemByApprovalId(tenantId, communityId,
                        context.approvalRequestId()).isPresent();
        if (batchSourced) {
            long arrearsDays = ChronoUnit.DAYS.between(billInfo.dueDate(), LocalDate.now(SHANGHAI));
            if (arrearsDays < 30) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "账单已不处于 30 天催缴节点，请重新发起审批");
            }
            String expectedBusinessKey = templates.businessKey(tenantId, billInfo, 30);
            if (!expectedBusinessKey.equals(draftReminder.getBusinessKey())) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "账单账期或到期日已变化，请重新发起审批");
            }
            if (!templates.content(30, billInfo).equals(draftReminder.getContent())) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "账单未缴金额已变化，请重新发起审批");
            }
        }
        return new Validated(task, draftReminder, batchSourced);
    }

    private record Validated(CollectionTask task, CollectionReminder reminder, boolean batchSourced) { }
}
