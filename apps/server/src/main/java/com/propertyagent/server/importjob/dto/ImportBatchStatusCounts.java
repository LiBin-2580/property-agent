package com.propertyagent.server.importjob.dto;

/**
 * 导入批次六状态全量计数（契约 ImportBatchStatusCounts，STATE-IMP-001）。
 *
 * <p>覆盖当前可信 Tenant/Community 全部仍保留批次，独立于当前分页；
 * 无记录的状态必须显式为 0，不得缺省。</p>
 */
public record ImportBatchStatusCounts(
        int UPLOADED,
        int VALIDATING,
        int INVALID,
        int READY,
        int CONFIRMED,
        int FAILED) {
}
