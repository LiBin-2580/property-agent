package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.customerservice.api.ConversationAutomationGate;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * ConversationAutomationGate 端口实现（agentbridge 模块提供）。
 *
 * <p>依赖方向：agentbridge → customerservice.api（单向，无环）。
 * 内部委托 AgentControlQueryService 查询 CONVERSATION 级 PAUSED 控制项；
 * RLS 自动注入租户过滤。</p>
 */
@Service
public class AgentControlConversationAutomationGate implements ConversationAutomationGate {

    private final AgentControlQueryService agentControlQueryService;

    public AgentControlConversationAutomationGate(AgentControlQueryService agentControlQueryService) {
        this.agentControlQueryService = agentControlQueryService;
    }

    @Override
    public boolean isConversationPaused(UUID tenantId, UUID communityId, UUID conversationId) {
        return agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId);
    }
}
