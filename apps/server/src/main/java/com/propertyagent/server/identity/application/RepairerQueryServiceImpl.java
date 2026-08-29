package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.identity.repository.InternalAccountRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class RepairerQueryServiceImpl implements RepairerQueryService {
    private final InternalAccountRepository repository;
    public RepairerQueryServiceImpl(InternalAccountRepository repository) { this.repository = repository; }
    @Override
    public boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID repairerId) {
        return repository.isActiveRepairer(tenantId, communityId, repairerId);
    }

    @Override
    public List<RepairerCandidate> listActiveRepairers(UUID tenantId, UUID communityId) {
        return repository.listActiveRepairers(tenantId, communityId).stream()
                .map(info -> new RepairerCandidate(info.id(), info.displayName()))
                .toList();
    }
}
