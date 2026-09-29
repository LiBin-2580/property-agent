package com.propertyagent.server.workorder.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** P016-B01-C03 批量工单派单契约 DTO。 */
public final class BatchWorkOrderAssignmentDtos {
    private BatchWorkOrderAssignmentDtos() { }

    public record Request(@NotEmpty @Size(max = 20) List<@Valid ItemRequest> items) { }

    public record ItemRequest(
            UUID workOrderId,
            @NotBlank @Pattern(regexp = "\\d{1,19}") String version,
            @NotBlank @Size(max = 64) String itemIdempotencyKey,
            @NotBlank @Size(max = 500) String reason,
            Instant expectedCompletionAt) { }

    public record Response(UUID batchId, String status, List<ItemResult> items,
            Instant createdAt, Instant completedAt, Instant expiresAt) { }

    public record ItemResult(UUID workOrderId, String status,
            WorkOrderDtos.WorkOrderResponse workOrder, ItemError error) { }

    public record ItemError(String type, String title, int status, String detail, String code) { }

    public record ConflictProblem(String type, String title, int status, String detail,
            String code, UUID batchId) { }

    public record ValidationProblem(String type, String title, int status, String detail, String code) { }
}
