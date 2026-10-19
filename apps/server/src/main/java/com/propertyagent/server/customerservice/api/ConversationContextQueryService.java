package com.propertyagent.server.customerservice.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    /** 获取上下文并排除本次触发消息，供 Agent 构造有界对话历史。 */
    ConversationContext getContext(UUID tenantId, UUID conversationId, UUID currentMessageId);

    /**
     * 查找业主最近的对话 ID（用于催缴通知路由）。
     *
     * @param tenantId       租户 ID
     * @param ownerAccountId 业主账号 ID
     * @return 最近对话 ID（不存在时为空）
     */
    Optional<UUID> findLatestConversationIdByOwner(UUID tenantId, UUID ownerAccountId);

    /** 催缴路由必须精确匹配租户、社区、业主与房屋。 */
    Optional<UUID> findLatestConversationId(UUID tenantId, UUID communityId, UUID ownerAccountId, UUID unitId);

    /**
     * 批量查询对话摘要（供 AgentControl 列表组装 scopeName），返回 key=conversationId 的映射。
     * 摘要只包含 displayName（如 ownerName + "的对话"）。
     */
    Map<UUID, String> findControlTargetNames(UUID tenantId, Collection<UUID> conversationIds);

    /**
     * 对话上下文。
     */
    record ConversationContext(
            UUID conversationId,
            String status,
            String controlState,
            UUID ownerAccountId,
            String ownerName,
            UUID unitId,
            List<ConversationMessageContext> recentMessages
    ) {
        public ConversationContext(UUID conversationId, String status, String controlState,
                                   UUID ownerAccountId, String ownerName, UUID unitId) {
            this(conversationId, status, controlState, ownerAccountId, ownerName, unitId, List.of());
        }
    }

    record ConversationMessageContext(
            UUID id,
            String senderType,
            String content,
            Instant createdAt
    ) {
    }
}
