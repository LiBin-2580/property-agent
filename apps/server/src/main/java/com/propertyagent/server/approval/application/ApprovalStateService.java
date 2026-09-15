package com.propertyagent.server.approval.application;

import com.propertyagent.server.approval.repository.ApprovalRequestRepository;
import com.propertyagent.server.approval.api.ApprovalTerminalEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
public class ApprovalStateService {
    private final ApprovalRequestRepository repository;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher eventPublisher;
    public ApprovalStateService(ApprovalRequestRepository repository, JdbcTemplate jdbc,
                                ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.eventPublisher = eventPublisher;
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void invalidateRequiresNew(UUID tenant, UUID community, UUID id, long version, String reason) {
        activate(tenant, community);
        var approval = repository.find(tenant, id);
        if (repository.invalidateOne(tenant, id, version, reason) == 1) {
            approval.ifPresent(a -> publish(tenant, community, a.actionType(), a.targetId(), "INVALIDATED"));
        }
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int expireIfDueRequiresNew(UUID tenant, UUID community, UUID id, java.time.Instant now) {
        activate(tenant, community);
        var approval = repository.find(tenant, id);
        int updated = repository.expireOne(tenant, community, id, now);
        if (updated == 1) {
            approval.ifPresent(a -> publish(tenant, community, a.actionType(), a.targetId(), "EXPIRED"));
        }
        return updated;
    }
    private void publish(UUID tenant, UUID community, String actionType, UUID targetId, String status) {
        eventPublisher.publishEvent(new ApprovalTerminalEvent(
                tenant, community, actionType, targetId, status));
    }
    private void activate(UUID tenant, UUID community) { jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenant.toString()); jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, community.toString()); }
}
