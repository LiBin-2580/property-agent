package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 失败任务重试命令（M8-3c SPI 输入）。
 *
 * @param tenantId    租户 ID
 * @param communityId 小区 ID
 * @param failedTaskId 失败任务 ID
 * @param sourceId    来源对象 ID
 * @param expectedVersion 期望版本（乐观锁）
 */
public record FailedTaskRetryCommand(
        UUID tenantId,
        UUID communityId,
        UUID failedTaskId,
        UUID sourceId,
        long expectedVersion
) {}
