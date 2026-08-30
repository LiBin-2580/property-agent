package com.propertyagent.server.workorder.application;

import com.propertyagent.server.workorder.api.TimeoutScanQueryPort;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * {@link TimeoutScanQueryPort} 实现，委托给 WorkOrderRepository。
 */
@Service
public class TimeoutScanQueryServiceImpl implements TimeoutScanQueryPort {

    private final WorkOrderRepository repository;

    public TimeoutScanQueryServiceImpl(WorkOrderRepository repository) {
        this.repository = repository;
    }

    @Override
    public void activateContext(UUID tenantId, UUID communityId) {
        repository.activateContext(tenantId, communityId);
    }

    @Override
    public List<TimeoutCandidate> findTimeoutCandidates(Instant now) {
        return repository.findTimeoutCandidates(now).stream()
                .map(c -> new TimeoutCandidate(
                        c.id(), c.tenantId(), c.communityId(), c.status(),
                        c.occurredAt(), c.occurrenceKey(),
                        c.acceptanceMinutes(), c.inspectionHours()))
                .toList();
    }
}
