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
