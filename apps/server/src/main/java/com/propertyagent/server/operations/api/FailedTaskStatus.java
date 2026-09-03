package com.propertyagent.server.operations.api;

/**
 * 失败任务状态（STATE-FT-001，M8-3a 契约冻结）。
 *
 * <p>FAILED → TAKEN_OVER / RETRY_SUBMITTED
 * TAKEN_OVER → RETRY_SUBMITTED
 * RETRY_SUBMITTED → RECOVERED / FAILED（回退）</p>
 */
public enum FailedTaskStatus {
    FAILED,
    TAKEN_OVER,
    RETRY_SUBMITTED,
    RECOVERED
}
