package com.propertyagent.server.importjob.repository;

import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.domain.ImportError;

import java.util.Collection;
import java.util.List;
import java.util.Map;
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

    // ---- 批次历史（10.b，FR-ADM-012：只读白名单查询） ----

    /** 当前 Tenant/Community 全部仍保留批次数（total，独立于分页）。 */
    long countBatchesByCommunity(UUID tenantId, UUID communityId);

    /** 按状态聚合批次数（返回 status → count；缺失状态由调用方补 0）。 */
    Map<String, Long> countBatchesByStatus(UUID tenantId, UUID communityId);

    /**
     * 历史分页（固定 createdAt DESC, id DESC）。
     *
     * <p>投影仅取白名单列（id/template_version/status/total_rows/valid_rows/
     * error_count/summary/created_at/confirmed_at），不查询 fileName/objectKey/createdBy，
     * 返回的 {@link ImportBatch} 仅作行载体，禁止序列化输出。</p>
     */
    List<ImportBatch> listBatchesPage(UUID tenantId, UUID communityId, long offset, int limit);

    // ---- 错误 ----
    long countErrors(UUID tenantId, UUID batchId);

    List<ImportError> listErrors(UUID tenantId, UUID batchId, long offset, int limit);

    /** 批量写入校验错误（错误报告与列表同源，FR-ADM-009）。 */
    void insertErrors(Collection<ImportError> errors);

    /** 重新校验时替换该批次错误集（错误列表始终反映当前校验结果）。 */
    int deleteErrorsByBatch(UUID tenantId, UUID batchId);
}