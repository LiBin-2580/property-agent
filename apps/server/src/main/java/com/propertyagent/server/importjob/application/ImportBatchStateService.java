package com.propertyagent.server.importjob.application;

import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.repository.ImportJobRepository;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 导入批次终态标记服务（P003-M2-3 发现 10）。
 *
 * <p>{@code markFailed} 必须位于独立 bean：确认失败时外层业务事务已标记
 * rollback-only，FAILED 状态需在 <strong>独立新事务</strong>（REQUIRES_NEW）落库，
 * 不受外层回滚影响。若与调用方（{@code ImportConfirmService.confirm}）同 class，
 * Spring 代理自调用会使 {@code @Transactional} 失效，FAILED 更新会随外层回滚丢失。</p>
 */
@Service
public class ImportBatchStateService {

    private static final Logger log = LoggerFactory.getLogger(ImportBatchStateService.class);

    private final ImportJobRepository importJobRepository;

    public ImportBatchStateService(ImportJobRepository importJobRepository) {
        this.importJobRepository = importJobRepository;
    }

    /** 置 FAILED（独立事务：业务写入已回滚，仅状态落库；FAILED 为终态，假设 1）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(UUID batchId) {
        TenantContext ctx = TenantContext.current();
        importJobRepository.findBatchById(ctx.tenantId(), batchId).ifPresent(batch -> {
            if (!ImportBatch.STATUS_CONFIRMED.equals(batch.getStatus())
                    && !ImportBatch.STATUS_FAILED.equals(batch.getStatus())) {
                batch.setStatus(ImportBatch.STATUS_FAILED);
                importJobRepository.updateBatch(batch);
                log.warn("确认失败，批次置 FAILED batchId={}", batchId);
            }
        });
    }
}