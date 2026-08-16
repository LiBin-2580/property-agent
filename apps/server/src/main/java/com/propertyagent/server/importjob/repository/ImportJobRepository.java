package com.propertyagent.server.importjob.repository;

import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.domain.ImportError;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 导入批次/错误仓库接口（importjob 模块内部使用）。
 *
 * <p>所有查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * 一律 selectList 规避 P003 §12 发现 1（selectOne 不触发 TenantSqlInterceptor）。</p>
 */
public interface ImportJobRepository {

    // ---- 批次 ----
    Optional<ImportBatch> findBatchById(UUID tenantId, UUID batchId);

    void insertBatch(ImportBatch batch);

    /** 乐观锁更新（@Version，confirm 并发防御，P003-M2-3 假设 7）。 */
    int updateBatch(ImportBatch batch);

    // ---- 错误 ----
    long countErrors(UUID tenantId, UUID batchId);

    List<ImportError> listErrors(UUID tenantId, UUID batchId, long offset, int limit);

    /** 批量写入校验错误（错误报告与列表同源，FR-ADM-009）。 */
    void insertErrors(Collection<ImportError> errors);

    /** 重新校验时替换该批次错误集（错误列表始终反映当前校验结果）。 */
    int deleteErrorsByBatch(UUID tenantId, UUID batchId);
}