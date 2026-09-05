package com.propertyagent.server.workorder.application;

import com.propertyagent.server.owner.api.OwnerWorkOrderSummaryQueryPort;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class OwnerWorkOrderSummaryQueryPortImpl implements OwnerWorkOrderSummaryQueryPort {

    private final WorkOrderRepository repository;

    public OwnerWorkOrderSummaryQueryPortImpl(WorkOrderRepository repository) {
        this.repository = repository;
    }

    @Override
    public long countByStatus(UUID tenantId, List<UUID> unitIds, String status) {
        return repository.countOwnerWorkOrders(tenantId, unitIds, status);
    }
}
