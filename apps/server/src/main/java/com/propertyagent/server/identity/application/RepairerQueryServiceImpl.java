package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.identity.repository.InternalAccountRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class RepairerQueryServiceImpl implements RepairerQueryService {
    private final InternalAccountRepository repository;
    public RepairerQueryServiceImpl(InternalAccountRepository repository) { this.repository = repository; }
    @Override
    public boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID repairerId) {
        return repository.isActiveRepairer(tenantId, communityId, repairerId);
    }
}
