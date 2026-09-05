package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.owner.api.OwnerConversationSummaryQueryPort;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class OwnerConversationSummaryQueryPortImpl implements OwnerConversationSummaryQueryPort {

    private final ConversationRepository repository;

    public OwnerConversationSummaryQueryPortImpl(ConversationRepository repository) {
        this.repository = repository;
    }

    @Override
    public long countUnreadByOwner(UUID tenantId, UUID ownerAccountId) {
        return repository.countUnreadByOwner(tenantId, ownerAccountId);
    }
}
