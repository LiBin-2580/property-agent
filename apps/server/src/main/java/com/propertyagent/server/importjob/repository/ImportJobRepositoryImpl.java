package com.propertyagent.server.importjob.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.domain.ImportError;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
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