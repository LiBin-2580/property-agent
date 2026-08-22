package com.propertyagent.server.customerservice.api;

import java.util.List;
import java.util.UUID;

/**
 * Agent 消息写入 API（@NamedInterface，供 agentbridge 调用）。
 *
 * <p>暴露 Agent 回复消息写入能力，内部委托 MessageSendService 实现。
 * 模块间只经 Application Service 互调（coding-conventions §2.2）。</p>
 */
public interface AgentMessageService {

    /**
     * Agent 回复消息写入。
     *
     * @param tenantId           租户 ID
     * @param conversationId     对话 ID（不存在时抛 NOT_FOUND）
     * @param content            回复内容
     * @param kind               ANSWER/CLARIFY
     * @param followUpQuestions  追问问题列表（可空）
     * @param referenceIds       来源引用 ID 列表（可空）
     * @param idempotencyKey     幂等键
     * @return 消息 ID
     */
    UUID sendAgentReply(UUID tenantId, UUID conversationId,
                        String content, String kind,
                        List<String> followUpQuestions,
                        List<AgentReplySource> referenceIds,
                        String idempotencyKey);

    /**
     * Agent 来源引用（API 层 DTO）。
     */
    record AgentReplySource(
            String reference,
            String title,
            String snippet
    ) {
    }

    /**
     * 发送结果。
     */
    record SendResult(
            UUID messageId,
            boolean replayed
    ) {
    }
}
