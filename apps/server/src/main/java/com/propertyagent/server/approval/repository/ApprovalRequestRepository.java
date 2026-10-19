package com.propertyagent.server.approval.repository;

import com.propertyagent.server.approval.dto.ApprovalDtos;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApprovalRequestRepository {
    UUID insert(UUID tenantId, UUID communityId, UUID requesterId, String requesterName,
            UUID targetId, long targetVersion, String targetSummary, String reason,
            String expectedSideEffects, String payloadJson, UUID previousId, Instant expiresAt);
    UUID insertWithActionType(UUID tenantId, UUID communityId, UUID requesterId, String requesterName,
            String requesterType,
            String actionType, String targetType, UUID targetId, long targetVersion,
            String targetSummary, String reason,
            String expectedSideEffects, String payloadJson, UUID previousId, Instant expiresAt,
            boolean requiresRole003);
    Optional<ApprovalDtos.ApprovalRequestResponse> find(UUID tenantId, UUID id);
    Optional<ApprovalDtos.ApprovalRequestResponse> findForUpdate(UUID tenantId, UUID id);
    List<ApprovalDtos.ApprovalRequestResponse> list(UUID tenantId, String status, UUID requesterId, List<Boolean> requiresRole003, boolean mine, long offset, int limit);
    List<ApprovalDtos.ApprovalRequestResponse> list(UUID tenantId, String status, List<String> orConditions, List<Object> orParams, long offset, int limit);
    long count(UUID tenantId, String status, UUID requesterId, List<Boolean> requiresRole003, boolean mine);
    long count(UUID tenantId, String status, List<String> orConditions, List<Object> orParams);
    int decide(UUID tenantId, UUID id, long version, String from, String to, UUID actorId, String actorName, String comment);
    int expireOne(UUID tenantId, UUID communityId, UUID id, Instant now);
    int invalidatePending(UUID tenantId, UUID communityId, UUID targetId, String reason);
    int invalidateOne(UUID tenantId, UUID id, long version, String reason);
    String payloadJson(UUID tenantId, UUID id);
}
