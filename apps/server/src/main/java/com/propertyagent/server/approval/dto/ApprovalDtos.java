package com.propertyagent.server.approval.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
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
    public record ApprovalRequestPage(long offset, long limit, long total, List<ApprovalRequestResponse> items,
            ApprovalRiskCounts riskCounts) { }
    public record ApprovalRiskCounts(
            @JsonProperty("L1") long l1, @JsonProperty("L2") long l2, @JsonProperty("L3") long l3) {
        public long total() { return l1 + l2 + l3; }
    }
    public record ApprovalActivityResponse(List<ApprovalActivityEvent> items) { }
    public record ApprovalActivityEvent(String type, Instant occurredAt,
            @JsonInclude(JsonInclude.Include.ALWAYS) String actorName) { }
    public record ApprovalDecisionRequest(@NotBlank @Size(max = 1000) String comment, UUID repairerId) { }
    public record ApprovalCommandResult(ApprovalRequestResponse payload, boolean replayed) { }
}
