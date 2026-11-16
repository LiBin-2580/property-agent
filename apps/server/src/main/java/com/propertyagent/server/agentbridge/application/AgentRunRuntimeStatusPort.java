package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class AgentRunRuntimeStatusPort implements TaskRuntimeStatusPort {

    private static final Set<String> AGENT_TYPES = Set.of(
            AgentRun.TYPE_CUSTOMER_SERVICE, AgentRun.TYPE_WORK_ORDER,
            AgentRun.TYPE_COLLECTION, AgentRun.TYPE_ORCHESTRATOR);

    private final RuntimeClient runtime;

    public AgentRunRuntimeStatusPort(RuntimeClient runtime) {
        this.runtime = runtime;
    }

    @Override
    public RuntimeStatus read(ReadRequest request) {
        if (request.agentType() == null || !AGENT_TYPES.contains(request.agentType())) {
            return new RuntimeStatus(Availability.UNAVAILABLE, null);
        }

        try {
            var result = runtime.readRuntimeRunStatus(request);
            if (result.isEmpty()) {
                return new RuntimeStatus(Availability.NOT_RECORDED, null);
            }
            Snapshot snapshot = result.get();
            // observedAt 取 PostgreSQL 时钟，不能与 Python 写入的时间直接校验先后。
            if (snapshot.status() == null || snapshot.createdAt() == null || snapshot.updatedAt() == null
                    || snapshot.observedAt() == null || snapshot.updatedAt().isBefore(snapshot.createdAt())) {
                return new RuntimeStatus(Availability.UNAVAILABLE, null);
            }
            return new RuntimeStatus(Availability.AVAILABLE, snapshot);
        } catch (RuntimeUnavailableException ex) {
            return new RuntimeStatus(Availability.UNAVAILABLE, null);
        }
    }
}
