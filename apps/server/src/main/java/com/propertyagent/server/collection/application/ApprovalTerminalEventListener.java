package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalTerminalEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Set;

/** 将恢复催缴审批的非批准终态同步回争议状态机。 */
@Component
public class ApprovalTerminalEventListener {

    private static final Set<String> RETURNABLE = Set.of(
            "REJECTED", "RETURNED", "WITHDRAWN", "EXPIRED", "INVALIDATED");

    private final ServiceDisputeApplicationService disputeService;

    public ApprovalTerminalEventListener(ServiceDisputeApplicationService disputeService) {
        this.disputeService = disputeService;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional
    public void onTerminal(ApprovalTerminalEvent event) {
        if ("COLLECTION_RESUME".equals(event.actionType()) && RETURNABLE.contains(event.status())) {
            disputeService.returnRecoveryToServiceResolved(event.tenantId(), event.targetId());
        }
    }
}
