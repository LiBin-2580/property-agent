package com.propertyagent.server.billing.application;

import com.propertyagent.server.approval.api.ApprovalTerminalEvent;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.Set;

/**
 * 收费标准调价审批的非批准终态同步（16.d）。
 *
 * <p>拒绝/退回/撤回/过期/失效时把申请置为 REJECTED 或 EXPIRED（不产生
 * charge_standard 或 history 变化，不做回滚——反向调整需再次发起申请）。
 * 与 ApprovalTerminalEventListener（collection 模块）同型。</p>
 */
@Component
public class ChargeStandardAdjustmentTerminalListener {

    private static final Set<String> REJECTED_STATUSES = Set.of("REJECTED", "RETURNED", "WITHDRAWN");

    private final BillingRepository repository;

    public ChargeStandardAdjustmentTerminalListener(BillingRepository repository) {
        this.repository = repository;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onTerminal(ApprovalTerminalEvent event) {
        if (!ChargeStandardAdjustmentExecutor.ACTION_TYPE.equals(event.actionType())) {
            return;
        }
        String status = REJECTED_STATUSES.contains(event.status()) ? "REJECTED"
                : Set.of("EXPIRED", "INVALIDATED").contains(event.status()) ? "EXPIRED" : null;
        if (status == null) {
            return;
        }
        TenantContext ctx = new TenantContext(event.tenantId(), event.communityId(), null);
        repository.activateContext(ctx);
        int updated = repository.markAdjustmentRejected(event.tenantId(), event.targetId(), status, Instant.now());
        if (updated != 1) {
            org.slf4j.LoggerFactory.getLogger(ChargeStandardAdjustmentTerminalListener.class)
                    .warn("adjustment terminal sync no-op tenantId={} adjustmentId={} status={}",
                            event.tenantId(), event.targetId(), status);
        }
    }
}
