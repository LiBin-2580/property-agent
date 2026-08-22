package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.customerservice.api.ConversationControlQueryService;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 暂停/接管检查（M4-2 接线 M3 ConversationControlQueryService，M4-3 补 PAUSED）。
 *
 * <p>对话被接管（HUMAN_TAKEOVER）时，写工具被拒绝（AC-008）。</p>
 */
@Component
public class ControlGate {

    private final ConversationControlQueryService conversationControlQueryService;

    public ControlGate(ConversationControlQueryService conversationControlQueryService) {
        this.conversationControlQueryService = conversationControlQueryService;
    }

    /**
     * 校验对话是否可写（未被接管/暂停）。
     *
     * @param ctx            工具上下文
     * @param conversationId 对话 ID
     * @throws BusinessException 对话被接管时 409 STATE_CONFLICT
     */
    public void assertWritable(ToolContext ctx, UUID conversationId) {
        if (!conversationControlQueryService.isAgentWriteAllowed(ctx.tenantId(), conversationId)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "对话已人工接管");
        }
        // TODO: M4-3 AgentControl（PAUSED）接线（P006-M4-3）
    }
}
