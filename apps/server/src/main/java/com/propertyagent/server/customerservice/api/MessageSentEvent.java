package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 消息发送成功事件（Outbox 模式，System Design §5.2/§10.3）。
 *
 * <p>定义在 customerservice.api（agentbridge 依赖它，方向单向，无环）；
 * 由 customerservice 在消息发送成功后发布；
 * agentbridge 的 AgentRunRegistrationListener 以 @TransactionalEventListener(BEFORE_COMMIT) 监听，
 * 同一业务事务内登记 agent_run（Outbox 一致性：登记失败回滚业务）。</p>
 *
 * @param tenantId       租户 ID
 * @param communityId    小区 ID
 * @param conversationId 对话 ID
 * @param messageId      消息 ID
 * @param senderType     发送方类型（OWNER/STAFF/AGENT）
 * @param channel        渠道（OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER）
 * @param content        消息原文（存储到 agent_run.payload，脱敏在 M4-4 上下文组装时处理）
 */
public record MessageSentEvent(
        UUID tenantId,
        UUID communityId,
        UUID conversationId,
        UUID messageId,
        String senderType,
        String channel,
        String content
) {
}
