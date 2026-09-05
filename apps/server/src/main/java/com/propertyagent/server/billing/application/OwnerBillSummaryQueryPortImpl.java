package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.owner.api.OwnerBillSummaryQueryPort;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class OwnerBillSummaryQueryPortImpl implements OwnerBillSummaryQueryPort {

    private final BillingRepository repository;

    public OwnerBillSummaryQueryPortImpl(BillingRepository repository) {
        this.repository = repository;
    }

    @Override
    public long countByStatus(UUID tenantId, List<UUID> unitIds, String status) {
        return repository.countOverdueByStatus(tenantId, unitIds, status);
    }
}
