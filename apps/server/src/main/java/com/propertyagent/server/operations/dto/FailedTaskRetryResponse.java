package com.propertyagent.server.operations.dto;

/**
 * 失败任务重试响应（API Contract FailedTaskRetryResponse，retry 202）。
 *
 * <p>包含 failedTask（失败任务当前状态）和 task（新创建的重试任务，TaskResponse 兼容）。</p>
 */
public record FailedTaskRetryResponse(
        FailedTaskResponse failedTask,
        TaskDetailResponse task
) {}
