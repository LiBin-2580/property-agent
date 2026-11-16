package com.propertyagent.server.operations.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.lang.Nullable;

import java.time.Instant;
import java.util.UUID;

/** 已通过任务详情授权的 Agent Run 只读 Runtime 状态。 */
public interface TaskRuntimeStatusPort {

    RuntimeStatus read(ReadRequest request);

    record ReadRequest(UUID runId, UUID tenantId, UUID communityId, String agentType) {}

    enum Availability {
        AVAILABLE, NOT_RECORDED, UNAVAILABLE
    }

    enum RunStatus {
        QUEUED, RUNNING, WAITING_APPROVAL, WAITING_HUMAN, SUCCEEDED, FAILED, CANCELLED
    }

    record Snapshot(RunStatus status, Instant createdAt, Instant updatedAt, Instant observedAt) {}

    record RuntimeStatus(
            Availability availability,
            @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Snapshot snapshot) {}
}
