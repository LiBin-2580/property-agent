package com.propertyagent.server.collection.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 催缴模块 DTO（契约对齐 docs/06-api-contract.yaml collection tag）。
 */
public final class CollectionDtos {

    private CollectionDtos() { }

    // ── 催缴任务 ──

    public record CollectionTaskResponse(
            UUID id,
            UUID billId,
            String billNo,
            String unitName,
            String ownerName,
            String status,
            String pausedReason,
            List<ReminderRecord> reminders,
            Instant nextActionAt,
            List<PaymentPromiseResponse> promises,
            List<ServiceDisputeResponse> disputes,
            UUID workOrderId,
            String workOrderNo,
            String workOrderStatus,
            Instant createdAt,
            String version
    ) { }

    public record CollectionTaskPage(long offset, long limit, long total, List<CollectionTaskResponse> items) { }

    /** 人工新建催缴任务请求（27.c）：以单张已逾期欠费账单为对象。 */
    public record CollectionTaskCreateRequest(
            @NotNull UUID billId
    ) { }

    // ── 提醒记录 ──

    public record ReminderRecord(
            UUID id,
            Integer sequence,
            Integer scheduledDay,
            Integer stage,
            String templateId,
            String content,
            Instant sentAt,
            String status,
            String skipReason,
            String channel,
            Instant createdAt,
            String deliveryStatus
    ) { }

    public record ReminderPage(long offset, long limit, long total, List<ReminderRecord> items,
                               long sentCount, long failedCount, long retryCount) { }

    public record ReminderSkipRequest(String reason) { }

    public record CollectionTaskDetail(
            UUID id,
            UUID billId,
            String billNo,
            String unitName,
            String ownerName,
            String status,
            Integer currentStage,
            String pausedReason,
            Instant nextActionAt,
            List<ReminderRecord> reminders,
            List<PaymentPromiseResponse> promises,
            List<ServiceDisputeResponse> disputes,
            UUID workOrderId,
            String workOrderNo,
            String workOrderStatus,
            Instant createdAt,
            String version
    ) { }

    // ── 缴费承诺 ──

    public record PaymentPromiseResponse(
            UUID id,
            UUID billId,
            String billNo,
            String unitName,
            String ownerName,
            LocalDate promisedDate,
            BigDecimal amount,
            UUID sourceMessageId,
            String status,
            UUID followUpTaskId,
            Instant createdAt
    ) { }

    public record PaymentPromisePage(long offset, long limit, long total, List<PaymentPromiseResponse> items) { }

    public record OwnerPaymentPromiseResponse(
            UUID id,
            UUID billId,
            LocalDate promisedDate,
            BigDecimal amount,
            String status,
            UUID followUpTaskId
    ) { }

    public record OwnerPaymentPromisePage(long offset, long limit, long total, List<OwnerPaymentPromiseResponse> items) { }

    // ── 服务争议 ──

    public record Decision(
            String outcome,
            String decidedBy,
            Instant decidedAt
    ) { }

    public record ServiceDisputeResponse(
            UUID id,
            UUID unitId,
            String unitName,
            String reason,
            String status,
            UUID sourceMessageId,
            UUID relatedWorkOrderId,
            Instant pausedAt,
            String pausedBy,
            String recoverySuggestion,
            Instant recoverySuggestedAt,
            Decision decision,
            String version,
            Instant createdAt
    ) { }

    public record ServiceDisputePage(long offset, long limit, long total, List<ServiceDisputeResponse> items) { }

    /** 28 催缴数据导出请求（契约 exportCollectionTasks；校验在服务层完成以给出精确错误码）。 */
    public record CollectionTaskExportRequest(
            LocalDate createdFrom,
            LocalDate createdTo,
            String status,
            Integer stage
    ) { }

    // ── 15.c/29 催缴策略（FR-COL-016）──

    /** 单个催缴节点的策略参数（V1 渠道仅 OWNER_WEB；enabled 必填，缺省视为 400 校验失败）。 */
    public record CollectionStrategyNode(@jakarta.validation.constraints.NotNull Boolean enabled, String channel) { }

    /** 催缴策略有效配置（SYSTEM_DEFAULT 或 CUSTOM）。 */
    public record CollectionStrategyResponse(
            java.util.Map<String, CollectionStrategyNode> nodes,
            String source,
            String version,
            Instant updatedAt
    ) { }

    /** 催缴策略全量更新请求（必须包含全部四个节点键）。 */
    public record CollectionStrategyUpdateRequest(java.util.Map<String, CollectionStrategyNode> nodes) { }
}
