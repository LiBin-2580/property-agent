package com.propertyagent.server.importjob.dto;

import java.util.List;

/**
 * 导入批次历史分页响应（契约 ImportBatchHistoryPage，FR-ADM-012）。
 *
 * <p>items 固定 `createdAt DESC, id DESC`；total 与 statusCounts 覆盖当前可信
 * Tenant/Community 全部仍保留批次，独立于当前页；三者来自同一数据库读快照。</p>
 */
public record ImportBatchHistoryPage(
        long offset,
        long limit,
        long total,
        List<ImportBatchHistoryItem> items,
        ImportBatchStatusCounts statusCounts) {
}
