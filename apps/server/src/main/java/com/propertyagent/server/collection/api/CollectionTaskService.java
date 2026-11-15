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
            String source,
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
            String source,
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
            Integer sequence,
            Integer scheduledDay,
            Integer stage,
            String templateId,
            String content,
            String status,
            Instant sentAt,
            String skipReason,
            String channel,
            Instant createdAt,
            String deliveryStatus
    ) {
    }

    record ReminderPage(long offset, long limit, long total,
                        List<ReminderBrief> items, long sentCount, long failedCount, long retryCount) { }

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

    ReminderPage queryReminders(UUID taskId, String status, LocalDate createdFrom,
                                LocalDate createdTo, long offset, int limit);

    /**
     * 28 催缴数据导出行（FR-COL-015 白名单列）。ownerPhone 由仓储层脱敏后填充，
     * 未脱敏手机号不进入应用层。
     */
    record CollectionTaskExportRow(
            UUID id,
            String billNo,
            String feeType,
            String unitName,
            String ownerName,
            String ownerPhone,
            String status,
            String source,
            String pausedReason,
            Integer currentStage,
            String unpaidAmount,
            LocalDate billDueDate,
            long reminderSentCount,
            long reminderFailedCount,
            long reminderRetryCount,
            long reminderSkippedCount,
            long reminderPendingCount,
            Instant createdAt
    ) {
    }
}
