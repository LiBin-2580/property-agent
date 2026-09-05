package com.propertyagent.server.owner.application;

import com.propertyagent.server.identity.api.OwnerUnitQueryService;
import com.propertyagent.server.owner.api.OwnerBillSummaryQueryPort;
import com.propertyagent.server.owner.api.OwnerConversationSummaryQueryPort;
import com.propertyagent.server.owner.api.OwnerWorkOrderSummaryQueryPort;
import com.propertyagent.server.owner.dto.OwnerDashboardSummary;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class OwnerDashboardService {

    private final OwnerBillSummaryQueryPort billPort;
    private final OwnerWorkOrderSummaryQueryPort workOrderPort;
    private final OwnerConversationSummaryQueryPort conversationPort;
    private final OwnerUnitQueryService unitQueryService;

    private static final List<String> OUTSTANDING_BILL_STATUSES = List.of("CONFIRMED_UNPAID", "PARTIALLY_PAID");
    private static final List<String> ACTIVE_WO_STATUSES = List.of(
            "PENDING_INFO", "PENDING_ASSIGNMENT", "PENDING_ACCEPTANCE", "IN_PROGRESS", "PENDING_INSPECTION");

    public OwnerDashboardService(OwnerBillSummaryQueryPort billPort,
                                  OwnerWorkOrderSummaryQueryPort workOrderPort,
                                  OwnerConversationSummaryQueryPort conversationPort,
                                  OwnerUnitQueryService unitQueryService) {
        this.billPort = billPort;
        this.workOrderPort = workOrderPort;
        this.conversationPort = conversationPort;
        this.unitQueryService = unitQueryService;
    }

    @Transactional(readOnly = true)
    public OwnerDashboardSummary summary() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null || ctx.operatorId() == null) {
            return new OwnerDashboardSummary(0, 0, 0);
        }
        UUID tenantId = ctx.tenantId();
        UUID ownerAccountId = ctx.operatorId();

        List<UUID> unitIds = unitQueryService.listBoundUnits(tenantId, ownerAccountId).stream()
                .map(OwnerUnitQueryService.BoundUnit::unitId).toList();

        long outstandingBills = unitIds.isEmpty() ? 0 :
                OUTSTANDING_BILL_STATUSES.stream()
                        .mapToLong(s -> billPort.countByStatus(tenantId, unitIds, s))
                        .sum();

        long activeWorkOrders = unitIds.isEmpty() ? 0 :
                ACTIVE_WO_STATUSES.stream()
                        .mapToLong(s -> workOrderPort.countByStatus(tenantId, unitIds, s))
                        .sum();

        long unreadMessages = conversationPort.countUnreadByOwner(tenantId, ownerAccountId);

        return new OwnerDashboardSummary(outstandingBills, activeWorkOrders, unreadMessages);
    }
}
