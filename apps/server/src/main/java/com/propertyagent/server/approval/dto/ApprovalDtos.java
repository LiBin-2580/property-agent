package com.propertyagent.server.approval.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApprovalDtos {
    private ApprovalDtos() { }
    public record ApprovalRequestResponse(UUID id, String actionType, String targetType, UUID targetId, String targetSummary,
            String targetVersion, String status, String riskLevel, boolean requiresRole003, UUID requesterId,
            String requesterName, String reason, String expectedSideEffects, String comment, UUID agentRunId,
            UUID previousRequestId, Instant createdAt, Instant expiresAt, UUID decidedById, String decidedByName,
            Instant decidedAt, String version) { }
    public record ApprovalRequestPage(long offset, long limit, long total, List<ApprovalRequestResponse> items) { }
    public record ApprovalDecisionRequest(@NotBlank @Size(max = 1000) String comment, UUID repairerId) { }
    public record ApprovalCommandResult(ApprovalRequestResponse payload, boolean replayed) { }
}
