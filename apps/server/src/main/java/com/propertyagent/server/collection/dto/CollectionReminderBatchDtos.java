package com.propertyagent.server.collection.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CollectionReminderBatchDtos {
    private CollectionReminderBatchDtos() { }

    public record SubmitRequest(List<UUID> taskIds) { }
    public record Counts(int total, int sent, int awaitingApproval, int skipped, int failed, int pending) { }
    public record Summary(UUID id, String status, Counts counts, Instant createdAt,
                          UUID createdBy, UUID parentBatchId, Instant completedAt) { }
    public record Item(UUID taskId, Integer stage, String status, String reasonCode,
                       UUID reminderId, UUID approvalId, UUID messageId, Instant processedAt) { }
    public record Batch(UUID id, String status, Counts counts, Instant createdAt,
                        UUID createdBy, UUID parentBatchId, Instant completedAt, List<Item> items) { }
    public record Submission(Batch batch, boolean replayed) { }
}
