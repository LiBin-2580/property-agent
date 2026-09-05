package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.AgentScopeConstants;
import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.customerservice.api.ConversationControlQueryService;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 暂停/接管检查（M4-2 接线 M3 ConversationControlQueryService，M4-3 补 PAUSED 三范围）。
 *
 * <p>对话被接管（HUMAN_TAKEOVER）或三范围任一 PAUSED 时，写工具被拒绝（AC-008）。
 * 只读工具（query-context/knowledge-search）不调 assertWritable，不受暂停影响（Agent Spec §5.3）。</p>
 */
@Component
public class ControlGate {

    private final ConversationControlQueryService conversationControlQueryService;
    private final AgentControlQueryService agentControlQueryService;
    private final ConversationContextQueryService conversationContextQueryService;

    public ControlGate(ConversationControlQueryService conversationControlQueryService,
                       AgentControlQueryService agentControlQueryService,
                       ConversationContextQueryService conversationContextQueryService) {
        this.conversationControlQueryService = conversationControlQueryService;
        this.agentControlQueryService = agentControlQueryService;
        this.conversationContextQueryService = conversationContextQueryService;
    }

    /**
     * 校验对话是否可写（未被接管/暂停）。
     *
     * <p>拒绝条件 = HUMAN_TAKEOVER（M3 isAgentWriteAllowed=false）
     * 或三范围任一 PAUSED：CONVERSATION(conversationId)、OWNER(ownerAccountId)、AGENT(agentType)。</p>
     *
     * @param ctx            工具上下文
     * @param conversationId 对话 ID；无对话目标的写工具传 {@code null}
     * @throws BusinessException 对话被接管或暂停时 409 STATE_CONFLICT
     */
    public void assertWritable(ToolContext ctx, UUID conversationId) {
        // 1. AGENT 级暂停对所有写工具生效，包括没有 conversationId 的工具。
        UUID agentScopeId = AgentScopeConstants.resolve(ctx.agentType());
        if (agentScopeId != null
                && agentControlQueryService.isPaused(ScopeType.AGENT, agentScopeId)) {
            throw new AgentPausedException();
        }

        // 无对话目标时，只需执行全局 Agent 门禁。
        if (conversationId == null) {
            return;
        }

        // 2. HUMAN_TAKEOVER 检查（M3）
        if (!conversationControlQueryService.isAgentWriteAllowed(ctx.tenantId(), conversationId)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "对话已人工接管");
        }

        // 3. CONVERSATION 级暂停
        if (agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "对话已暂停，Agent 写操作被拒绝");
        }

        // 4. OWNER 级暂停（经 ConversationContextQueryService 查 ownerAccountId）
        ConversationContextQueryService.ConversationContext context =
                conversationContextQueryService.getContext(ctx.tenantId(), conversationId);
        if (context != null && context.ownerAccountId() != null
                && agentControlQueryService.isPaused(ScopeType.OWNER, context.ownerAccountId())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "业主已暂停，Agent 写操作被拒绝");
        }
    }
}
