package com.propertyagent.server.importjob.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 导入批次响应（契约 ImportBatchResponse，FR-ADM-007）。
 *
 * <p>taskId 为批次最近一次校验任务（长任务资源，202 轮询）；
 * summary 结构见 {@link ImportSummary}（契约 ImportBatchSummary：
 * created/updated/conflicts）。</p>
 */
public record ImportBatchResponse(
        UUID id,
        String fileName,
        String templateVersion,
        String status,
        Integer totalRows,
        Integer validRows,
        Integer errorCount,
        ImportSummary summary,
        UUID taskId,
        Instant createdAt,
        Instant confirmedAt) {

    /** 契约 ImportBatchSummary（新增/更新/冲突统计，FR-ADM-009）。 */
    public record ImportSummary(int created, int updated, int conflicts) {
    }
}