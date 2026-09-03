package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 来源任务脱敏快照（M8-4c TaskQueryPort 返回值）。
 *
 * @param id            任务 ID
 * @param sourceType    来源类型（IMPORT_BATCH/WORKFLOW_TASK/AGENT_RUN）
 * @param type          任务类型
 * @param status        任务状态
 * @param attempts      尝试次数
 * @param lastError     最后错误（脱敏）
 * @param resultSummary 结果摘要
 * @param correlationId 关联 ID
 * @param version       来源版本
 * @param createdAt     创建时间
 * @param finishedAt    完成时间（可空）
 */
public record TaskSnapshot(
        UUID id,
        String sourceType,
        String type,
        String status,
        int attempts,
        String lastError,
        String resultSummary,
        String correlationId,
        long version,
        Instant createdAt,
        Instant finishedAt
) {}
