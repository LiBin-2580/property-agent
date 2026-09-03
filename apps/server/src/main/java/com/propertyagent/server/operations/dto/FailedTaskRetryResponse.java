package com.propertyagent.server.operations.dto;

/**
 * 失败任务重试响应（API Contract FailedTaskRetryResponse，retry 202）。
 */
public record FailedTaskRetryResponse(
        FailedTaskResponse failedTask,
        String retryTaskType,
        java.util.UUID retryTaskId
) {}
