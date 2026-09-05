package com.propertyagent.server.operations.dto;

import com.propertyagent.server.operations.api.TaskSnapshot;

import java.time.Instant;
import java.util.UUID;

/**
 * 统一任务详情响应 DTO（API Contract TaskResponse，M8-4c）。
 *
 * <p>version 为 String（OpenAPI 定义 string/null）。
 * status 经过规范化，对齐 TaskState 枚举。</p>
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
        String version,
        Instant createdAt,
        Instant finishedAt
) {
    public static TaskDetailResponse fromSnapshot(TaskSnapshot s) {
        return new TaskDetailResponse(
                s.id(),
                s.type(),
                normalizeStatus(s.status(), s.sourceType()),
                s.sourceType(),
                s.id(),
                s.attempts(),
                s.lastError(),
                s.resultSummary(),
                s.correlationId(),
                s.version() != null ? String.valueOf(s.version()) : null,
                s.createdAt(),
                s.finishedAt()
        );
    }

    /**
     * 来源状态 → TaskState 规范化。
     * TaskState: PENDING, RUNNING, SUCCEEDED, RETRY_WAIT, FAILED, CANCELLED
     */
    static String normalizeStatus(String status, String sourceType) {
        if (status == null) return "PENDING";
        return switch (status) {
            // 通用状态
            case "PENDING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED" -> status;
            // AgentRun 特有
            case "QUEUED" -> "PENDING";
            case "WAITING_APPROVAL", "WAITING_HUMAN" -> "RETRY_WAIT";
            // ImportBatch 特有
            case "UPLOADED" -> "PENDING";
            case "VALIDATING" -> "RUNNING";
            case "INVALID", "READY", "CONFIRMED" -> "SUCCEEDED";
            // WorkflowTask 特有
            case "RETRY_SUBMITTED" -> "RETRY_WAIT";
            // 兜底
            default -> "PENDING";
        };
    }
}
