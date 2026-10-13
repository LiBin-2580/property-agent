package com.propertyagent.server.billing.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** M6 billing HTTP DTO 集合；字段与 OpenAPI v1.0.2 保持一致。 */
public final class BillingDtos {

    private BillingDtos() {
    }

    public record ChargeStandardCreateRequest(
            @NotBlank @Size(max = 64) String name,
            @NotBlank String feeType,
            @NotNull @DecimalMin(value = "0.00") BigDecimal unitPrice,
            @NotBlank String billingPeriod,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo) {
    }

    public record ChargeStandardUpdateRequest(
            @NotBlank @Size(max = 64) String name,
            @NotNull @DecimalMin(value = "0.00") BigDecimal unitPrice,
            @NotBlank String billingPeriod,
            LocalDate effectiveTo) {
    }

    public record ChargeStandardResponse(
            UUID id, String name, String feeType, String unitPrice,
            String billingPeriod, String status, LocalDate effectiveFrom,
            LocalDate effectiveTo, String version) {
    }

    public record ChargeStandardPage(long offset, long limit, long total,
                                     List<ChargeStandardResponse> items) {
    }

    public record BillPreviewRequest(
            @NotBlank String feeType,
            @NotNull LocalDate periodStart,
            @NotNull LocalDate periodEnd,
            List<UUID> unitIds) {
    }

    public record BillPreviewItem(
            UUID unitId, String unitName, String basis, String amount,
            boolean ok, String errorCode, String errorMessage) {
    }

    public record BillPreviewSummary(int unitCount, String totalAmount) {
    }

    public record BillPreviewResponse(
            UUID previewId, List<BillPreviewItem> items, int errorCount,
            BillPreviewSummary summary, Instant expiresAt) {
    }

    public record BillGenerateRequest(@NotNull UUID previewId) {
    }

    public record BillResponse(
            UUID id, String no, UUID unitId, String unitName, String ownerName,
            String feeType, LocalDate periodStart, LocalDate periodEnd, String basis,
            String amount, String paidAmount, String unpaidAmount, LocalDate dueDate,
            String status, Instant confirmedAt, Instant cancelledAt, String version) {
    }

    public record BillPage(long offset, long limit, long total, List<BillResponse> items) {
    }

    public record PaymentAllocationRequest(@NotNull UUID billId,
                                           @NotNull @DecimalMin(value = "0.01") BigDecimal amount) {
    }

    public record PaymentCreateRequest(
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            @NotNull Instant paidAt,
            @NotBlank String method,
            @Size(max = 128) String reference,
            @Size(max = 500) String note,
            @NotEmpty List<@Valid PaymentAllocationRequest> allocations) {
    }

    public record PaymentAllocationSummary(UUID id, UUID billId, String billNo, String amount) {
    }

    public record PaymentResponse(
            UUID id, String amount, Instant paidAt, String method, String reference,
            String note, List<PaymentAllocationSummary> allocations, String version) {
    }

    public record AdjustmentSummary(
            UUID id, String type, String amount, String reason,
            String operatorName, Instant createdAt) {
    }

    public record PaymentSummary(
            UUID id, String amount, Instant paidAt, String method, String reference,
            List<PaymentAllocationSummary> allocations) {
    }

    public record BillDetailResponse(
            UUID id, String no, UUID unitId, String unitName, String ownerName,
            String feeType, LocalDate periodStart, LocalDate periodEnd, String basis,
            String amount, String paidAmount, String unpaidAmount, LocalDate dueDate,
            String status, Instant confirmedAt, Instant cancelledAt, String version,
            List<PaymentSummary> payments, List<AdjustmentSummary> adjustments,
            UUID collectionTaskId, UUID disputeId) {
    }

    public record PaymentAdjustmentCreateRequest(
            @NotBlank String type,
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record PaymentAdjustmentResponse(
            UUID id, UUID paymentId, String type, String amount,
            String reason, Instant createdAt) {
    }

    public record BillCancelRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record ArrearsItemResponse(
            UUID billId, String billNo, String unitName, String ownerName,
            String feeType, LocalDate dueDate, String unpaidAmount, int arrearsDays,
            String collectionStatus, String disputeStatus) {
    }

    public record ArrearsStageCounts(long days1To6, long days7To14, long days15To29, long days30Plus) {
    }

    public record ArrearsPage(long offset, long limit, long total, LocalDate asOfDate,
                              ArrearsStageCounts stageCounts, List<ArrearsItemResponse> items) {
    }

    public record CollectionRateStats(
            LocalDate periodStart, LocalDate periodEnd, String confirmedAmount,
            String collectedAmount, BigDecimal rate, String cashReceivedAmount,
            String cancelledAmount, String notDueAmount) {
    }

    public record ReceiptAmounts(String registeredAmount, String adjustedAmount, String netAmount) {
    }

    public record ReceiptMonth(String month, ReceiptAmounts amounts) {
    }

    public record ReceiptChannel(String method, ReceiptAmounts amounts) {
    }

    public record BillTrendResponse(String timeZone, String startMonth, String endMonth,
            java.time.Instant asOf, List<ReceiptMonth> monthlyReceipts,
            List<ReceiptChannel> channels, ReceiptAmounts totals, CollectionRateStats collectionRate) {
    }

    public record OwnerBillResponse(
            UUID id, String feeType, LocalDate periodStart, LocalDate periodEnd,
            String amount, String paidAmount, String unpaidAmount,
            LocalDate dueDate, String status) {
    }

    public record OwnerBillPage(long offset, long limit, long total, List<OwnerBillResponse> items) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OwnerBillDetailResponse(
            UUID id, String feeType, LocalDate periodStart, LocalDate periodEnd,
            String amount, String paidAmount, String unpaidAmount, LocalDate dueDate,
            String status, String basis, String paymentMethod, String voucherReference,
            List<String> adjustmentNotes) {
    }
}
