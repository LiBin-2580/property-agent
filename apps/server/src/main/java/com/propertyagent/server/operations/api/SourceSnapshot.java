package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 来源对象脱敏快照（M8-3c SPI 返回值）。
 *
 * @param sourceId             来源对象 ID
 * @param taskType             来源任务类型
 * @param currentState         来源当前状态
 * @param currentVersion       来源当前版本
 * @param retryable            是否可重试
 * @param trustedBusinessDomain 可信业务域（由来源计算，客户端不得传入）
 * @param correlationId        关联 ID
 */
public record SourceSnapshot(
        UUID sourceId,
        String taskType,
        String currentState,
        long currentVersion,
        boolean retryable,
        String trustedBusinessDomain,
        String correlationId
) {}
