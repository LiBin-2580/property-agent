package com.propertyagent.server.importjob.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 导入批次历史条目（契约 ImportBatchHistoryItem，FR-ADM-012）。
 *
 * <p>白名单字段（10.b Child Spec）：仅含批次元数据与既有汇总；
 * 不含 fileName/objectKey/createdBy/taskId，不携带文件或逐行错误。</p>
 */
public record ImportBatchHistoryItem(
        UUID id,
        String templateVersion,
        String status,
        Integer totalRows,
        Integer validRows,
        Integer errorCount,
        ImportBatchResponse.ImportSummary summary,
        Instant createdAt,
        Instant confirmedAt) {
}
