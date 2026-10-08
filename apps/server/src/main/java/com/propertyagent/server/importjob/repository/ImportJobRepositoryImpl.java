package com.propertyagent.server.importjob.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.domain.ImportError;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 导入批次/错误仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律 selectList（P003 §12 发现 1：selectOne 不触发
 * TenantSqlInterceptor）；更新显式携带租户条件（编码约定 §2.6）。</p>
 */
@Repository
public class ImportJobRepositoryImpl implements ImportJobRepository {

    private final ImportBatchMapper batchMapper;
    private final ImportErrorMapper errorMapper;

    public ImportJobRepositoryImpl(ImportBatchMapper batchMapper, ImportErrorMapper errorMapper) {
        this.batchMapper = batchMapper;
        this.errorMapper = errorMapper;
    }

    @Override
    public Optional<ImportBatch> findBatchById(UUID tenantId, UUID batchId) {
        return batchMapper.selectList(new LambdaQueryWrapper<ImportBatch>()
                        .eq(ImportBatch::getTenantId, tenantId)
                        .eq(ImportBatch::getId, batchId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public void insertBatch(ImportBatch batch) {
        batchMapper.insert(batch);
    }

    @Override
    public int updateBatch(ImportBatch batch) {
        return batchMapper.updateById(batch);
    }

    @Override
    public long countBatchesByCommunity(UUID tenantId, UUID communityId) {
        return batchMapper.selectCount(new LambdaQueryWrapper<ImportBatch>()
                .eq(ImportBatch::getTenantId, tenantId)
                .eq(ImportBatch::getCommunityId, communityId));
    }

    @Override
    public Map<String, Long> countBatchesByStatus(UUID tenantId, UUID communityId) {
        Map<String, Long> counts = new HashMap<>();
        // QueryWrapper 字符串列聚合（MyBatis-Plus 标准 API；status 列无 CHECK 约束，
        // 缺失状态由应用层按契约六状态补 0）
        for (Map<String, Object> row : batchMapper.selectMaps(
                new QueryWrapper<ImportBatch>()
                        .select("status", "count(*) AS cnt")
                        .eq("tenant_id", tenantId)
                        .eq("community_id", communityId)
                        .groupBy("status"))) {
            Object status = row.get("status");
            Object cnt = row.get("cnt");
            if (status != null && cnt != null) {
                counts.put(status.toString(), ((Number) cnt).longValue());
            }
        }
        return counts;
    }

    @Override
    public List<ImportBatch> listBatchesPage(UUID tenantId, UUID communityId, long offset, int limit) {
        return batchMapper.selectList(new LambdaQueryWrapper<ImportBatch>()
                .select(ImportBatch::getId, ImportBatch::getTemplateVersion, ImportBatch::getStatus,
                        ImportBatch::getTotalRows, ImportBatch::getValidRows, ImportBatch::getErrorCount,
                        ImportBatch::getSummary, ImportBatch::getCreatedAt, ImportBatch::getConfirmedAt)
                .eq(ImportBatch::getTenantId, tenantId)
                .eq(ImportBatch::getCommunityId, communityId)
                .orderByDesc(ImportBatch::getCreatedAt)
                .orderByDesc(ImportBatch::getId)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countErrors(UUID tenantId, UUID batchId) {
        return errorMapper.selectCount(new LambdaQueryWrapper<ImportError>()
                .eq(ImportError::getTenantId, tenantId)
                .eq(ImportError::getBatchId, batchId));
    }

    @Override
    public List<ImportError> listErrors(UUID tenantId, UUID batchId, long offset, int limit) {
        return errorMapper.selectList(new LambdaQueryWrapper<ImportError>()
                .eq(ImportError::getTenantId, tenantId)
                .eq(ImportError::getBatchId, batchId)
                .orderByAsc(ImportError::getRowNo)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public void insertErrors(Collection<ImportError> errors) {
        for (ImportError error : errors) {
            errorMapper.insert(error);
        }
    }

    @Override
    public int deleteErrorsByBatch(UUID tenantId, UUID batchId) {
        return errorMapper.delete(new LambdaUpdateWrapper<ImportError>()
                .eq(ImportError::getTenantId, tenantId)
                .eq(ImportError::getBatchId, batchId));
    }
}