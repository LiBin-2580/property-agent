package com.propertyagent.server.approval.repository;

import com.propertyagent.server.approval.dto.ApprovalDtos;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApprovalRequestRepository {
    UUID insert(UUID tenantId, UUID communityId, UUID requesterId, String requesterName, UUID targetId, long targetVersion, String reason, UUID repairerId, Instant expectedAt, UUID previousId);
    Optional<ApprovalDtos.ApprovalRequestResponse> find(UUID tenantId, UUID id);
    List<ApprovalDtos.ApprovalRequestResponse> list(UUID tenantId, String status, UUID requesterId, long offset, int limit);
    long count(UUID tenantId, String status, UUID requesterId);
    int decide(UUID tenantId, UUID id, long version, String from, String to, UUID actorId, String actorName, String comment);
    int expire(UUID tenantId, Instant now);
}
