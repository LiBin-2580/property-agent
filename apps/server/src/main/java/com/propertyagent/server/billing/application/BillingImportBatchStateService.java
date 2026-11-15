package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 收费标准导入批次失败落态（31）。
 *
 * <p>确认事务写入失败时，外层事务回滚会带走同事务内的状态更新，
 * 因此 {@code FAILED} 落态必须在独立事务（REQUIRES_NEW）中完成，
 * 与 importjob 的 ImportBatchStateService 同型。</p>
 */
@Service
public class BillingImportBatchStateService {

    private final BillingRepository repository;

    public BillingImportBatchStateService(BillingRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(TenantContext ctx, UUID batchId) {
        repository.activateContext(ctx);
        repository.markImportBatchFailed(ctx.tenantId(), batchId);
    }
}
