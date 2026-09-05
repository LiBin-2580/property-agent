package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 重试提交结果（M8-3c SPI 返回值）。
 *
 * @param newTaskId 新创建的任务 ID（AgentRun.agentRunId 或 WorkflowTask.id）
 */
public record RetrySubmission(UUID newTaskId) {}
