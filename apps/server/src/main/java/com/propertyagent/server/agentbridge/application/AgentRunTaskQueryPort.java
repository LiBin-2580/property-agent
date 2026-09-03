package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.operations.api.TaskQueryPort;
import com.propertyagent.server.operations.api.TaskSnapshot;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * AgentRun 任务查询端口实现（M8-4c）。
 *
 * <p>operations 通过 TaskQueryPort 查询 AgentRun 脱敏快照，
 * 不直查 agent_run 表。</p>
 */
@Component
public class AgentRunTaskQueryPort implements TaskQueryPort {

    private final AgentRunRepository agentRunRepository;

    public AgentRunTaskQueryPort(AgentRunRepository agentRunRepository) {
        this.agentRunRepository = agentRunRepository;
    }

    @Override
    public String sourceType() {
        return "AGENT_RUN";
    }

    @Override
    public Optional<TaskSnapshot> findById(UUID tenantId, UUID communityId, UUID taskId) {
        return agentRunRepository.findByAgentRunId(tenantId, taskId)
                .filter(run -> run.getTenantId().equals(tenantId))
                .map(run -> new TaskSnapshot(
                        run.getAgentRunId(),
                        "AGENT_RUN",
                        run.getAgentType(),
                        run.getStatus(),
                        run.getAttempts() != null ? run.getAttempts() : 0,
                        sanitizeError(run.getLastError()),
                        null, // resultSummary — 不暴露完整 payload
                        run.getCorrelationId(),
                        run.getVersion() != null ? run.getVersion() : 0L,
                        run.getCreatedAt(),
                        isTerminal(run.getStatus()) ? run.getUpdatedAt() : null
                ));
    }

    private static String sanitizeError(String error) {
        if (error == null) return null;
        // 截断长错误，移除可能的敏感信息
        return error.length() > 500 ? error.substring(0, 500) + "..." : error;
    }

    private static boolean isTerminal(String status) {
        return AgentRun.STATUS_SUCCEEDED.equals(status)
                || AgentRun.STATUS_FAILED.equals(status)
                || AgentRun.STATUS_CANCELLED.equals(status);
    }
}
