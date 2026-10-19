package com.propertyagent.server.collection.api;

import java.util.UUID;

/**
 * 催缴提醒公共命令服务（@NamedInterface）。
 *
 * <p>Worker 和 Agent 必须调用同一个服务，保证状态机和安全门禁一致。
 * 流程：prepare → claim(原子 PENDING/RETRY→SENDING) → send → complete(SENT/FAILED)。
 * FAILED 重试复用原记录，禁止重新 insert。</p>
 */
public interface CollectionReminderCommandService {

    /** 发送策略（27.d-S1）：每日扫描/Agent 只复用已有会话，批量与批量来源 D30 可建专用会话。 */
    enum SendPolicy {
        EXISTING_ONLY,
        AUTO_CREATE
    }

    /** 发送结果；messageId 为空时 reasonCode 说明保守跳过或失败原因。 */
    record ReminderSendResult(UUID messageId, String reasonCode) {
        public static ReminderSendResult sent(UUID messageId) {
            return new ReminderSendResult(messageId, null);
        }

        public static ReminderSendResult failed(String reasonCode) {
            return new ReminderSendResult(null, reasonCode);
        }
    }

    /**
     * 准备提醒（幂等）。
     *
     * <p>若 businessKey 已存在且为 SENT/SKIPPING/SENDING，返回已有记录 ID。
     * 若 businessKey 已存在且为 FAILED/RETRY，返回已有记录 ID（重试）。
     * 若不存在，创建 PENDING 记录。</p>
     *
     * @return 提醒 ID（新建或已有）
     */
    UUID prepareReminder(UUID tenantId, UUID communityId,
                         UUID taskId, int stage,
                         String templateId, String content,
                         String channel, String businessKey);

    /** 在账单与房屋业务锁内刷新仍可发送节点的确定性内容；终态和发送中节点拒绝修改。 */
    int refreshRetryableReminder(UUID tenantId, UUID communityId, UUID taskId, UUID reminderId,
                                 String expectedStatus, String templateId, String content, String channel);

    /**
     * 原子 claim 并发送提醒。
     *
     * <p>原子 PENDING/RETRY → SENDING → 发送 → SENT/FAILED。
     * 并发调用时只有一个能 claim 成功。</p>
     *
     * @return 消息 ID（发送成功时），null（发送失败或已被 claim）
     */
    UUID claimAndSend(UUID tenantId, UUID communityId,
                      UUID reminderId,
                      UUID ownerAccountId, UUID unitId);

    /**
     * 原子 claim 并发送提醒（显式发送策略，27.d-S1）。
     *
     * <p>{@link SendPolicy#EXISTING_ONLY} 保持既有语义：无对话或发送异常时落 FAILED。
     * {@link SendPolicy#AUTO_CREATE} 由批量催缴使用：无专用会话时创建，异常向上抛出由
     * 调用方整体回滚；人工待处理时返回 {@code HUMAN_FOLLOWUP_PENDING}。</p>
     *
     * @param origin AUTO_CREATE 时必须提供可信来源
     */
    ReminderSendResult claimAndSend(UUID tenantId, UUID communityId,
                                    UUID reminderId,
                                    UUID ownerAccountId, UUID unitId,
                                    SendPolicy policy,
                                    com.propertyagent.server.customerservice.api.SystemNotificationOrigin origin);

    /**
     * DAY_30 创建催缴函草稿并触发审批。
     *
     * <p>创建 DRAFT_LETTER reminder，然后调用 ApprovalRequestService。</p>
     *
     * @return 审批请求 ID
     */
    UUID createLetterDraftAndApprove(UUID tenantId, UUID communityId,
                                     UUID taskId, long taskVersion,
                                     int stage, String templateId,
                                     String content, String businessKey,
                                     String billDescription);

    UUID createLetterDraftAndApprove(UUID tenantId, UUID communityId,
                                     UUID taskId, long taskVersion,
                                     int stage, String templateId,
                                     String content, String businessKey,
                                     String billDescription,
                                     com.propertyagent.server.approval.api.ApprovalRequestService.RequesterType requesterType,
                                     UUID requesterId, String requesterName);
}
