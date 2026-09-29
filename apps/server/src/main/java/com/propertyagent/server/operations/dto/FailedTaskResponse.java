package com.propertyagent.server.operations.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 失败任务响应 DTO（API Contract FailedTaskResponse，M8-3a 冻结）。
 */
public record FailedTaskResponse(
        UUID id,
        String sourceType,
        UUID sourceId,
        String businessDomain,
        String taskType,
        String status,
        int attempts,
        int maxAttempts,
        int manualRetryCount,
        int manualRetryLimit,
        String lastErrorCode,
        String lastErrorMessage,
        boolean retryable,
        String correlationId,
        UUID takeoverBy,
        Instant takeoverAt,
        UUID takeoverWorkItemId,
        UUID retryTaskId,
        long version,
        Instant createdAt,
        Instant updatedAt
) {}
