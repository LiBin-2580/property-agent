package com.propertyagent.server.operations.dto;

import com.propertyagent.server.operations.api.TaskSnapshot;

import java.time.Instant;
import java.util.UUID;

/**
 * 统一任务详情响应 DTO（API Contract TaskResponse，M8-4c）。
 */
public record TaskDetailResponse(
        UUID id,
        String type,
        String status,
        String sourceType,
        UUID sourceId,
        int attempts,
        String lastError,
        String resultSummary,
        String correlationId,
        Long version,
        Instant createdAt,
        Instant finishedAt
) {
    public static TaskDetailResponse fromSnapshot(TaskSnapshot s) {
        return new TaskDetailResponse(
                s.id(),
                s.type(),
                s.status(),
                s.sourceType(),
                s.id(), // sourceId = taskId for unified query
                s.attempts(),
                s.lastError(),
                s.resultSummary(),
                s.correlationId(),
                s.version(),
                s.createdAt(),
                s.finishedAt()
        );
    }
}
