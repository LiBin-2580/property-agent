package com.propertyagent.server.workorder.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Work-order HTTP DTOs aligned with API Contract v1.1.8. */
public final class WorkOrderDtos {
    private WorkOrderDtos() { }
    public record CreateWorkOrderRequest(@NotNull UUID unitId, @Size(max = 64) String category,
            @NotBlank @Size(max = 2000) String description,
            @NotBlank @Pattern(regexp = "^1[3-9]\\d{9}$") @Size(max = 20) String contactPhone) { }
    public record CreateOwnerWorkOrderRequest(@NotNull UUID unitId, @Size(max = 64) String category,
            @NotBlank @Size(max = 2000) String description,
            @NotBlank @Pattern(regexp = "^1[3-9]\\d{9}$") @Size(max = 20) String contactPhone,
            Boolean attachmentsPending) {
        public CreateWorkOrderRequest order() {
            return new CreateWorkOrderRequest(unitId, category, description, contactPhone);
        }
    }
    public record CompleteOwnerAttachmentsRequest(@NotNull @Size(max = 9) List<@NotNull UUID> attachmentIds) { }
    public record CancelWorkOrderRequest(@NotBlank @Size(max = 500) String reason) { }
    public record RejectWorkOrderRequest(@NotBlank @Size(max = 500) String reason) { }
    public record ExpectedCompletionRequest(@NotNull Instant expectedCompletionAt, @Size(max = 500) String reason) { }
    public record TimeoutSettingsRequest(@jakarta.validation.constraints.Min(1) int acceptanceTimeoutMinutes, @jakarta.validation.constraints.Min(1) int inspectionTimeoutHours) { }
    public record TimeoutSettingsResponse(int effectiveAcceptanceTimeoutMinutes, int effectiveInspectionTimeoutHours, String source, String version) { }
    public record WorkOrderPage(long offset, long limit, long total, List<WorkOrderResponse> items) { }
    public record WorkOrderStatistics(String timeZone, LocalDate trendStartDate, LocalDate trendEndDate,
            List<DailyCreatedCount> dailyCreatedTrend, WorkOrderSlaSnapshot slaSnapshot) { }
    public record DailyCreatedCount(LocalDate date, long count) { }
    public record WorkOrderSlaSnapshot(Instant asOf, long overdueCount, long incompleteTimeFactCount) { }
    public record OwnerWorkOrderPage(long offset, long limit, long total, List<OwnerWorkOrderResponse> items) { }
    public record OwnerCancelRequest(@NotBlank @Size(max = 500) String reason) { }
    public record WorkOrderResponse(UUID id, String no, UUID unitId, String unitName, String ownerName,
            String category, String description, String status, String riskLevel, UUID assignedRepairerId,
            String assignedRepairerName, Instant expectedCompletionAt, boolean cancelRequested,
            Instant createdAt, Instant updatedAt, String version) { }
    public record OwnerWorkOrderResponse(UUID id, String no, UUID unitId, String unitName, String category,
            String description, String status, boolean cancelRequested, boolean canCancel,
            Instant createdAt, Instant completedAt, String version) { }
    public record FileReference(UUID fileId, String fileName, String mimeType, long sizeBytes) { }
    public record TimelineEvent(UUID id, Instant at, String actorType, String actorName, String action,
            String fromState, String toState, String comment, UUID approvalRequestId) { }
    public record AssignmentHistory(UUID id, UUID repairerId, String repairerName, String status,
            Instant assignedAt, Instant acceptedAt, Instant rejectedAt, String rejectReason) { }
    public record WorkOrderConversationSource(UUID conversationId, UUID sourceMessageId) { }
    public record WorkOrderDetailResponse(UUID id, String no, UUID unitId, String unitName, String ownerName,
            String category, String description, String status, String riskLevel,
            UUID recommendedRepairerId, String recommendedRepairerName, String recommendationReason,
            BigDecimal classificationConfidence, String l3Reason, Instant classifiedAt,
            UUID assignedRepairerId,
            String assignedRepairerName, Instant expectedCompletionAt, boolean cancelRequested,
            String cancelRequestReason, String rejectReason, String ownerFeedback, boolean reopenRequested,
            boolean closedWithoutOwnerConfirmation, List<FileReference> attachments,
            List<AssignmentHistory> assignmentHistory, List<TimelineEvent> timeline,
            Instant createdAt, String version, WorkOrderConversationSource source) { }
    public record OwnerWorkOrderDetailResponse(UUID id, String no, UUID unitId, String unitName,
            String category, String description, String status, String repairerNote, String completionSummary,
            boolean cancelRequested, boolean reopenRequested, boolean closedWithoutOwnerConfirmation,
            List<FileReference> attachments, List<TimelineEvent> timeline, Instant createdAt, String version) { }
    public record CreationResult(Object response, boolean replayed) { }
    public record AssignmentRequest(UUID repairerId, Instant expectedCompletionAt, @NotBlank @Size(max = 500) String reason, UUID previousRequestId) { }
    public record AssignmentDeferredResponse(String outcome, UUID approvalRequestId, UUID workItemId, String reason) { }
    public record AssignmentCommandResult(Object payload, boolean replayed) { }
    public record InspectionRequest(boolean passed, @Size(max = 500) String comment) { }
    public record RepairRejectRequest(@NotBlank @Size(max = 500) String reason) { }
    public record RepairProgressRequest(@NotBlank @Size(max = 2000) String content, List<UUID> attachmentIds) { }
    public record RepairProgressResponse(UUID id, String content, Instant createdAt) { }
    public record RepairCompleteRequest(@NotBlank @Size(max = 2000) String summary, List<UUID> attachmentIds) { }
    public record OwnerFeedbackRequest(boolean satisfied, @Size(max = 500) String comment) { }
    public record ConfirmWorkOrderReopenRequest(boolean approved, @Size(max = 500) String comment) { }
    public record RepairWorkOrderResponse(UUID id, String no, UUID unitId, String unitName, String unitAddress,
            String category, String description, String status, String riskLevel, String contactPhone,
            Instant expectedCompletionAt, List<FileReference> attachments, List<TimelineEvent> timeline,
            Instant createdAt, String version) { }
    public record RepairWorkOrderPage(long offset, long limit, long total, List<RepairWorkOrderResponse> items) { }
}
