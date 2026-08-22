package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Agent Run 上下文解析器（X-Agent-Run-Id → ToolContext）。
 *
 * <p>从 X-Agent-Run-Id 头查 agent_run 表，存在且状态非终态时构建 ToolContext；
 * 不存在或终态返回 404 NOT_FOUND（不泄露存在性）。</p>
 *
 * <p>终态：SUCCEEDED/FAILED/CANCELLED。</p>
 */
@Component
public class AgentRunContextResolver {

    private static final Set<String> TERMINAL_STATUSES = Set.of(
            AgentRun.STATUS_SUCCEEDED,
            AgentRun.STATUS_FAILED,
            AgentRun.STATUS_CANCELLED
    );

    private final AgentRunRepository agentRunRepository;

    public AgentRunContextResolver(AgentRunRepository agentRunRepository) {
        this.agentRunRepository = agentRunRepository;
    }

    /**
     * 解析 X-Agent-Run-Id 头为 ToolContext。
     *
     * @param agentRunIdHeader X-Agent-Run-Id 头（UUID 字符串）
     * @return ToolContext（tenantId/communityId/agentRunId/agentType/correlationId）
     * @throws BusinessException 不存在或终态时 404 NOT_FOUND
     */
    public ToolContext resolve(String agentRunIdHeader) {
        UUID agentRunId;
        try {
            agentRunId = UUID.fromString(agentRunIdHeader);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "Agent Run 不存在");
        }

        // selectList 纪律（coding-conventions §2.6）
        List<AgentRun> runs = agentRunRepository.selectByAgentRunId(agentRunId);
        if (runs.isEmpty()) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "Agent Run 不存在");
        }

        AgentRun run = runs.get(0);
        if (TERMINAL_STATUSES.contains(run.getStatus())) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "Agent Run 已结束");
        }

        return new ToolContext(
                run.getTenantId(),
                run.getCommunityId(),
                run.getAgentRunId(),
                run.getAgentType(),
                run.getCorrelationId()
        );
    }
}
