package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 对话上下文只读查询服务（@NamedInterface，供 agentQueryContext 工具调用）。
 *
 * <p>返回对话基本信息（status/controlState）+ 业主脱敏信息。</p>
 */
public interface ConversationContextQueryService {

    /**
     * 获取对话上下文。
     *
     * @param tenantId       租户 ID
     * @param conversationId 对话 ID
     * @return 对话上下文（不存在时返回 null，由工具端点按 404 处理）
     */
    ConversationContext getContext(UUID tenantId, UUID conversationId);

    /**
     * 对话上下文。
     */
    record ConversationContext(
            UUID conversationId,
            String status,
            String controlState,
            UUID ownerAccountId,
            String ownerName,
            UUID unitId
    ) {
    }
}
