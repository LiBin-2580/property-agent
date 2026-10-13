package com.propertyagent.server.collection.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 催缴任务查询 API（@NamedInterface，供 controller 和 agent 调用）。
 */
public interface CollectionTaskService {

    record CollectionTaskBrief(
            UUID id,
            UUID billId,
            String billNo,
            String unitName,
            String ownerName,
            String status,
            String pausedReason,
            Instant nextActionAt,
            Instant createdAt,
            long version
    ) {
    }

    record CollectionTaskPage(long offset, long limit, long total, List<CollectionTaskBrief> items) {
    }

    CollectionTaskPage list(String status, UUID unitId, LocalDate createdFrom,
                            LocalDate createdTo, String keyword, long offset, int limit);

    record CollectionTaskDetail(
            UUID id,
            UUID billId,
            String billNo,
            UUID unitId,
            String unitName,
            UUID ownerAccountId,
            String ownerName,
            String status,
            String pausedReason,
            Integer currentStage,
            Instant nextActionAt,
            Instant createdAt,
            long version,
            List<ReminderBrief> reminders,
            List<PromiseBrief> promises,
            List<DisputeBrief> disputes,
            UUID workOrderId,
            String workOrderNo,
            String workOrderStatus
    ) {
    }

    record ReminderBrief(
            UUID id,
            Integer stage,
            String templateId,
            String content,
            String status,
            Instant sentAt,
            String skipReason
    ) {
    }

    record PromiseBrief(
            UUID id,
            LocalDate promisedDate,
            BigDecimal amount,
            String status
    ) {
    }

    record DisputeBrief(
            UUID id,
            UUID unitId,
            String reason,
            String status,
            Instant createdAt
    ) {
    }

    CollectionTaskDetail getDetail(UUID taskId);
}
