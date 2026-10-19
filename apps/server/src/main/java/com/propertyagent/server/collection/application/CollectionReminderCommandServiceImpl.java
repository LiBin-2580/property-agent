package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.collection.api.CollectionReminderCommandService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.customerservice.api.SystemNotificationOrigin;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * 催缴提醒公共命令服务实现。
 *
 * <p>Worker 和 Agent 共用此服务，保证状态机一致。
 * 核心：claim 使用 DB 行锁（UPDATE WHERE status IN (...)）保证原子性。</p>
 */
@Service
public class CollectionReminderCommandServiceImpl implements CollectionReminderCommandService {

    private static final Logger log = LoggerFactory.getLogger(CollectionReminderCommandServiceImpl.class);
    private static final UUID SYSTEM_REQUESTER_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final CollectionReminderRepository reminderRepository;
    private final CollectionNotificationPort notificationPort;
    private final ApprovalRequestService approvalRequestService;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionUnitLockService unitLockService;
    private final CollectionTaskRepository taskRepository;

    public CollectionReminderCommandServiceImpl(
            CollectionReminderRepository reminderRepository,
            CollectionNotificationPort notificationPort,
            ApprovalRequestService approvalRequestService,
            ServiceDisputeRepository disputeRepository,
            CollectionUnitLockService unitLockService,
            CollectionTaskRepository taskRepository) {
        this.reminderRepository = reminderRepository;
        this.notificationPort = notificationPort;
        this.approvalRequestService = approvalRequestService;
        this.disputeRepository = disputeRepository;
        this.unitLockService = unitLockService;
        this.taskRepository = taskRepository;
    }

    @Override
    @Transactional
    public UUID prepareReminder(UUID tenantId, UUID communityId,
                                 UUID taskId, int stage,
                                 String templateId, String content,
                                 String channel, String businessKey) {
        // 幂等：先按 businessKey 查找，再按 taskId+stage 查找（防 task+stage 唯一约束冲突）
        var existing = reminderRepository.findByBusinessKey(tenantId, businessKey);
        if (existing.isEmpty()) {
            existing = reminderRepository.findByTaskIdAndStage(tenantId, taskId, stage);
        }
        if (existing.isPresent()) {
            CollectionReminder prev = existing.get();
            // 终态或进行中，不重复创建
            if (CollectionReminder.STATUS_SENT.equals(prev.getStatus())
                    || CollectionReminder.STATUS_SKIPPED.equals(prev.getStatus())
                    || CollectionReminder.STATUS_DRAFT_LETTER.equals(prev.getStatus())
                    || CollectionReminder.STATUS_SENDING.equals(prev.getStatus())) {
                log.debug("提醒已存在且为终态/进行中 id={} status={}", prev.getId(), prev.getStatus());
                return prev.getId();
            }
            // PENDING/RETRY：直接返回已有 ID
            if (CollectionReminder.STATUS_PENDING.equals(prev.getStatus())
                    || CollectionReminder.STATUS_RETRY.equals(prev.getStatus())) {
                return prev.getId();
            }
            // FAILED → RETRY：标记为可重试，返回已有 ID
            if (CollectionReminder.STATUS_FAILED.equals(prev.getStatus())) {
                if (reminderRepository.transitionStatus(tenantId, prev.getId(), CollectionReminder.STATUS_FAILED,
                        CollectionReminder.STATUS_RETRY, null) != 1) {
                    return reminderRepository.findById(tenantId, prev.getId()).map(CollectionReminder::getId).orElse(prev.getId());
                }
                log.info("FAILED 提醒标记为 RETRY id={}", prev.getId());
                return prev.getId();
            }
            return prev.getId();
        }

        // 新建 PENDING 提醒
        CollectionReminder reminder = new CollectionReminder();
        reminder.setId(UUID.randomUUID());
        reminder.setTenantId(tenantId);
        reminder.setCommunityId(communityId);
        reminder.setTaskId(taskId);
        reminder.setStage(stage);
        reminder.setTemplateId(templateId);
        reminder.setContent(content);
        reminder.setChannel(channel != null ? channel : "OWNER_WEB");
        reminder.setBusinessKey(businessKey);
        reminder.setStatus(CollectionReminder.STATUS_PENDING);
        reminder.setCreatedAt(Instant.now());
        reminder.setUpdatedAt(Instant.now());
        reminderRepository.insert(reminder);
        log.info("创建 PENDING 提醒 reminderId={} stage=D{} businessKey={}", reminder.getId(), stage, businessKey);
        return reminder.getId();
    }

    @Override
    @Transactional
    public int refreshRetryableReminder(UUID tenantId, UUID communityId, UUID taskId, UUID reminderId,
            String expectedStatus, String templateId, String content, String channel) {
        if (!CollectionReminder.STATUS_PENDING.equals(expectedStatus)
                && !CollectionReminder.STATUS_FAILED.equals(expectedStatus)
                && !CollectionReminder.STATUS_RETRY.equals(expectedStatus)) {
            return 0;
        }
        return reminderRepository.refreshRetryableContent(tenantId, communityId, taskId, reminderId,
                expectedStatus, templateId, content, channel);
    }

    @Override
    @Transactional
    public UUID claimAndSend(UUID tenantId, UUID communityId,
                              UUID reminderId,
                              UUID ownerAccountId, UUID unitId) {
        return claimAndSend(tenantId, communityId, reminderId, ownerAccountId, unitId,
                SendPolicy.EXISTING_ONLY, null).messageId();
    }

    @Override
    @Transactional
    public ReminderSendResult claimAndSend(UUID tenantId, UUID communityId,
                              UUID reminderId,
                              UUID ownerAccountId, UUID unitId,
                              SendPolicy policy,
                              SystemNotificationOrigin origin) {
        if (policy == null) {
            policy = SendPolicy.EXISTING_ONLY;
        }
        if (policy == SendPolicy.AUTO_CREATE && origin == null) {
            throw new IllegalArgumentException("AUTO_CREATE 必须提供可信系统通知来源");
        }
        unitLockService.lock(tenantId, unitId);
        if (disputeRepository.findOpenByUnitId(tenantId, unitId).isPresent()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "该房屋存在未关闭争议，催缴已暂停");
        }
        // 1. 原子 claim：PENDING/RETRY → SENDING
        int claimed = reminderRepository.claimForSending(tenantId, reminderId);
        if (claimed == 0) {
            log.debug("提醒已被其他进程 claim 或不在可发送状态 reminderId={}", reminderId);
            return ReminderSendResult.failed("NOT_CLAIMED");
        }

        // 2. 读取 reminder 内容
        CollectionReminder reminder = reminderRepository.findById(tenantId, reminderId)
                .orElse(null);
        if (reminder == null) {
            log.error("claim 成功但找不到 reminder reminderId={}", reminderId);
            return ReminderSendResult.failed("REMINDER_MISSING");
        }

        if (policy == SendPolicy.AUTO_CREATE) {
            // 严格路径：异常向上抛出，由调用方整体回滚；人工待处理时保守跳过。
            CollectionNotificationPort.Delivery delivery = notificationPort.sendCollectionNotification(
                    tenantId, communityId, ownerAccountId, unitId,
                    reminder.getContent(), reminder.getBusinessKey(), origin);
            if (delivery.messageId() == null) {
                completeOrFail(tenantId, reminderId, CollectionReminder.STATUS_FAILED, null,
                        "HUMAN_FOLLOWUP_PENDING");
                log.info("系统通知保守跳过 reminderId={} reason=HUMAN_FOLLOWUP_PENDING", reminderId);
                return ReminderSendResult.failed("HUMAN_FOLLOWUP_PENDING");
            }
            completeOrFail(tenantId, reminderId, CollectionReminder.STATUS_SENT, Instant.now(), null);
            log.info("系统通知发送成功 reminderId={} messageId={}", reminderId, delivery.messageId());
            return ReminderSendResult.sent(delivery.messageId());
        }

        // 3. 既有路径：无对话/发送异常落 FAILED，保持扫描与 Agent 的旧语义。
        UUID messageId = null;
        String skipReason = null;
        try {
            messageId = notificationPort.sendOwnerReminder(
                    tenantId, communityId,
                    ownerAccountId, unitId,
                    reminder.getContent(), reminder.getBusinessKey());
            if (messageId == null) {
                skipReason = "无对话上下文";
            }
        } catch (Exception ex) {
            skipReason = "站内消息发送失败";
            log.warn("催缴通知发送失败 reminderId={} errorType={}", reminderId, ex.getClass().getSimpleName());
        }

        // 4. SENDING → SENT/FAILED
        if (messageId != null) {
            completeOrFail(tenantId, reminderId, CollectionReminder.STATUS_SENT, Instant.now(), null);
            log.info("提醒发送成功 reminderId={} messageId={}", reminderId, messageId);
            return ReminderSendResult.sent(messageId);
        }
        completeOrFail(tenantId, reminderId, CollectionReminder.STATUS_FAILED, null, skipReason);
        log.info("提醒发送失败 reminderId={} reason={}", reminderId, skipReason);
        return ReminderSendResult.failed("MESSAGE_NOT_CREATED");
    }

    /** 消息与提醒状态必须同生共死：状态未按预期更新时回滚整个事务。 */
    private void completeOrFail(UUID tenantId, UUID reminderId, String targetStatus,
            Instant sentAt, String skipReason) {
        if (reminderRepository.completeSending(tenantId, reminderId, targetStatus, sentAt, skipReason) != 1) {
            throw new IllegalStateException("COLLECTION_REMINDER_STATUS_CHANGED");
        }
    }

    @Override
    @Transactional
    public UUID createLetterDraftAndApprove(UUID tenantId, UUID communityId,
                                             UUID taskId, long taskVersion,
                                             int stage, String templateId,
                                             String content, String businessKey,
                                             String billDescription) {
        return createLetterDraftAndApprove(tenantId, communityId, taskId, taskVersion, stage,
                templateId, content, businessKey, billDescription,
                ApprovalRequestService.RequesterType.SYSTEM, SYSTEM_REQUESTER_ID, "系统定时任务");
    }

    @Override
    @Transactional
    public UUID createLetterDraftAndApprove(UUID tenantId, UUID communityId,
                                             UUID taskId, long taskVersion,
                                             int stage, String templateId,
                                             String content, String businessKey,
                                             String billDescription,
                                             ApprovalRequestService.RequesterType requesterType,
                                             UUID requesterId, String requesterName) {
        var task = taskRepository.findById(tenantId, taskId)
                .filter(value -> communityId.equals(value.getCommunityId()))
                .orElseThrow(() -> new com.propertyagent.server.shared.BusinessException("NOT_FOUND",
                        org.springframework.http.HttpStatus.NOT_FOUND, "催缴任务不存在"));
        unitLockService.lock(tenantId, task.getUnitId());
        task = taskRepository.findById(tenantId, taskId)
                .filter(value -> communityId.equals(value.getCommunityId()))
                .orElseThrow(() -> new com.propertyagent.server.shared.BusinessException("NOT_FOUND",
                        org.springframework.http.HttpStatus.NOT_FOUND, "催缴任务不存在"));
        if (!com.propertyagent.server.collection.domain.CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
            throw new com.propertyagent.server.shared.BusinessException("STATE_CONFLICT",
                    org.springframework.http.HttpStatus.CONFLICT, "催缴任务已暂停或结束，不能创建催缴函");
        }
        // 幂等：先按 businessKey 查找，再按 taskId+stage 查找
        var existing = reminderRepository.findByBusinessKey(tenantId, businessKey);
        if (existing.isEmpty()) {
            existing = reminderRepository.findByTaskIdAndStage(tenantId, taskId, stage);
        }

        UUID reminderId;
        if (existing.isPresent()) {
            CollectionReminder prev = existing.get();
            // 终态：跳过
            if (CollectionReminder.STATUS_SENT.equals(prev.getStatus())) {
                log.debug("催缴函已发送 businessKey={}", businessKey);
                return prev.getId();
            }
            if (CollectionReminder.STATUS_SKIPPED.equals(prev.getStatus())) {
                log.debug("催缴函提醒已跳过 businessKey={}", businessKey);
                return prev.getId();
            }
            // DRAFT_LETTER：已有草稿，跳过
            if (CollectionReminder.STATUS_DRAFT_LETTER.equals(prev.getStatus())) {
                log.debug("催缴函草稿已存在 businessKey={}", businessKey);
                return approvalRequestService.findPendingCollectionLetterSend(
                                tenantId, communityId, taskId, task.getVersion())
                        .orElseThrow(() -> new com.propertyagent.server.shared.BusinessException(
                                "APPROVAL_NOT_PENDING", org.springframework.http.HttpStatus.CONFLICT,
                                "催缴函草稿没有有效的待审批请求"));
            }
            // FAILED/RETRY/PENDING：复用原记录，更新为 DRAFT_LETTER
            if (!CollectionReminder.STATUS_FAILED.equals(prev.getStatus())
                    && !CollectionReminder.STATUS_RETRY.equals(prev.getStatus())
                    && !CollectionReminder.STATUS_PENDING.equals(prev.getStatus())) {
                throw new com.propertyagent.server.shared.BusinessException("STATE_CONFLICT",
                        org.springframework.http.HttpStatus.CONFLICT, "当前提醒状态不能创建催缴函草稿");
            }
            if (reminderRepository.transitionStatus(tenantId, prev.getId(), prev.getStatus(),
                    CollectionReminder.STATUS_DRAFT_LETTER, content) != 1) {
                throw new com.propertyagent.server.shared.BusinessException("STATE_CONFLICT",
                        org.springframework.http.HttpStatus.CONFLICT, "提醒状态已变化，不能创建催缴函草稿");
            }
            reminderId = prev.getId();
            log.info("复用已有 reminder 更新为 DRAFT_LETTER reminderId={}", reminderId);
        } else {
            // 新建 DRAFT_LETTER reminder
            CollectionReminder reminder = new CollectionReminder();
            reminder.setId(UUID.randomUUID());
            reminder.setTenantId(tenantId);
            reminder.setCommunityId(communityId);
            reminder.setTaskId(taskId);
            reminder.setStage(stage);
            reminder.setTemplateId(templateId);
            reminder.setContent(content);
            reminder.setChannel("OWNER_WEB");
            reminder.setBusinessKey(businessKey);
            reminder.setStatus(CollectionReminder.STATUS_DRAFT_LETTER);
            reminder.setCreatedAt(Instant.now());
            reminderRepository.insert(reminder);
            reminderId = reminder.getId();
            log.info("新建 DRAFT_LETTER reminder reminderId={}", reminderId);
        }

        // 触发审批，调用方显式传入 STAFF 或 SYSTEM 来源。
        ApprovalRequestService.Created created = approvalRequestService.createCollectionLetterSend(
                tenantId, communityId,
                taskId, taskVersion,
                billDescription,
                null, null,
                requesterType, requesterId, requesterName);

        log.info("DAY_30 审批已创建 reminderId={} approvalId={}", reminderId, created.id());
        return created.id();
    }
}
