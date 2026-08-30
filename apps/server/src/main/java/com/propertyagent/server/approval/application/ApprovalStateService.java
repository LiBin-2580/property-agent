package com.propertyagent.server.approval.application;

import com.propertyagent.server.approval.repository.ApprovalRequestRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
public class ApprovalStateService {
    private final ApprovalRequestRepository repository; private final JdbcTemplate jdbc;
    public ApprovalStateService(ApprovalRequestRepository repository, JdbcTemplate jdbc) { this.repository = repository; this.jdbc = jdbc; }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void invalidateRequiresNew(UUID tenant, UUID community, UUID id, long version, String reason) { activate(tenant, community); repository.invalidateOne(tenant, id, version, reason); }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expireRequiresNew(UUID tenant, UUID community, UUID id, long version) { activate(tenant, community); repository.decide(tenant, id, version, "PENDING", "EXPIRED", null, null, "审批已过期"); }
    private void activate(UUID tenant, UUID community) { jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenant.toString()); jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, community.toString()); }
}
