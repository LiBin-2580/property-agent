package com.propertyagent.server.agentbridge.application;

import java.util.UUID;

/**
 * 工具调用上下文（AgentRunContextResolver 从 agent_run 记录构建）。
 *
 * <p>Tenant/Community 只从 agent_run 记录建立，不信任工具载荷（System Design §6.2）。</p>
 */
public record ToolContext(
        UUID tenantId,
        UUID communityId,
        UUID agentRunId,
        String agentType,
        String correlationId
) {
}
