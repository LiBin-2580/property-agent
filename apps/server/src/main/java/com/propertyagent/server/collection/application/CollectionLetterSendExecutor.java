package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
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

import java.time.Instant;
import java.util.UUID;

/**
 * COLLECTION_LETTER_SEND 审批执行器（M7-5）。
 *
 * <p>校验 DRAFT_LETTER 存在 + 未暂停 + 仍欠费 → 写入业主消息成功后更新为 SENT。</p>
 */
@Component
public class CollectionLetterSendExecutor implements ApprovalActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(CollectionLetterSendExecutor.class);

    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final CollectionBillingQueryService billingQuery;
    private final CollectionNotificationPort notificationPort;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionUnitLockService unitLockService;

    public CollectionLetterSendExecutor(CollectionTaskRepository taskRepository,
                                         CollectionReminderRepository reminderRepository,
                                         CollectionBillingQueryService billingQuery,
                                         CollectionNotificationPort notificationPort,
                                         ServiceDisputeRepository disputeRepository,
                                         CollectionUnitLockService unitLockService) {
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.billingQuery = billingQuery;
        this.notificationPort = notificationPort;
        this.disputeRepository = disputeRepository;
        this.unitLockService = unitLockService;
    }

    @Override
    public String actionType() {
        return "COLLECTION_LETTER_SEND";
    }

    @Override
    public void validate(ApprovalActionContext context) {
        UUID taskId = context.targetId();
        CollectionTask task = taskRepository.findById(context.tenantId(), taskId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));

        unitLockService.lock(context.tenantId(), task.getUnitId());
        task = taskRepository.findById(context.tenantId(), taskId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));

        if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不在 ACTIVE 状态");
        }
        if (disputeRepository.findOpenByUnitId(context.tenantId(), task.getUnitId()).isPresent()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "该房屋存在未关闭争议，催缴函不可发送");
        }

        if (task.getVersion() != context.targetVersion()) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "催缴任务版本已变化");
        }

        // 校验 DRAFT_LETTER 提醒存在
        var draftReminder = reminderRepository.findByTaskIdAndStage(context.tenantId(), taskId, 30)
                .filter(r -> CollectionReminder.STATUS_DRAFT_LETTER.equals(r.getStatus()));
        if (draftReminder.isEmpty()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴函草稿不存在或状态不正确");
        }

        // 校验账单仍欠费
        var billInfo = billingQuery.findBillForCollection(context.tenantId(), task.getBillId());
        if (billInfo.isEmpty() || billInfo.get().unpaidAmount().signum() <= 0) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "账单已缴清或不存在，无需发送催缴函");
        }
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void execute(ApprovalActionContext context) {
        log.info("执行催缴函发送 taskId={} actorId={}", context.targetId(), context.actorId());

        CollectionTask task = taskRepository.findById(context.tenantId(), context.targetId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));
        unitLockService.lock(context.tenantId(), task.getUnitId());
        task = taskRepository.findById(context.tenantId(), context.targetId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));
        if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())
                || disputeRepository.findOpenByUnitId(context.tenantId(), task.getUnitId()).isPresent()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "催缴任务已暂停或房屋存在未关闭争议");
        }
        if (task.getVersion() != context.targetVersion()) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "催缴任务版本已变化");
        }

        // 查找已有的 DRAFT_LETTER 提醒
        CollectionReminder draftReminder = reminderRepository.findByTaskIdAndStage(
                context.tenantId(), context.targetId(), 30)
                .filter(r -> CollectionReminder.STATUS_DRAFT_LETTER.equals(r.getStatus()))
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴函草稿不存在"));

        // 发送通知；只有拿到已写入的站内消息 ID 才能标记 SENT。
        UUID messageId;
        try {
            messageId = notificationPort.sendOwnerReminder(
                    context.tenantId(), context.communityId(),
                    task.getOwnerAccountId(), task.getUnitId(),
                    draftReminder.getContent(), draftReminder.getBusinessKey());
        } catch (Exception ex) {
            log.warn("催缴函发送失败 taskId={}: {}", context.targetId(), ex.getMessage());
            throw new BusinessException("SEND_FAILED", HttpStatus.INTERNAL_SERVER_ERROR, "催缴函发送失败: " + ex.getMessage());
        }
        if (messageId == null) {
            throw new BusinessException("SEND_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "催缴函发送失败: 未创建业主消息");
        }

        // 更新 DRAFT_LETTER 为 SENT
        draftReminder.setStatus(CollectionReminder.STATUS_SENT);
        draftReminder.setSentAt(Instant.now());
        draftReminder.setUpdatedAt(Instant.now());
        reminderRepository.update(draftReminder);

        log.info("催缴函已发送 taskId={} reminderId={}", context.targetId(), draftReminder.getId());
    }
}
