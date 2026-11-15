package com.propertyagent.server.billing.controller;

import com.propertyagent.server.billing.application.BillingApplicationService;
import com.propertyagent.server.billing.dto.BillingDtos;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** M6 billing 与 owner-billing 契约适配。 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class BillingController {

    private final BillingApplicationService service;
    private final com.propertyagent.server.billing.application.ChargeStandardAdjustmentService adjustmentService;

    public BillingController(BillingApplicationService service,
                             com.propertyagent.server.billing.application.ChargeStandardAdjustmentService adjustmentService) {
        this.service = service;
        this.adjustmentService = adjustmentService;
    }

    @GetMapping("/charge-standards")
    public BillingDtos.ChargeStandardPage listChargeStandards(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String feeType,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listChargeStandards(keyword, feeType, status, offset, limit);
    }

    @PostMapping("/charge-standards")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingDtos.ChargeStandardResponse createChargeStandard(
            @Valid @RequestBody BillingDtos.ChargeStandardCreateRequest request) {
        return service.createChargeStandard(request);
    }

    @PutMapping("/charge-standards/{standardId}")
    public BillingDtos.ChargeStandardResponse updateChargeStandard(
            @PathVariable UUID standardId,
            @Valid @RequestBody BillingDtos.ChargeStandardUpdateRequest request,
            @RequestHeader("If-Match") String ifMatch) {
        return service.updateChargeStandard(standardId, request, ifMatch);
    }

    @PostMapping("/charge-standards/{standardId}/disable")
    public BillingDtos.ChargeStandardResponse disableChargeStandard(
            @PathVariable UUID standardId,
            @RequestHeader("If-Match") String ifMatch) {
        return service.disableChargeStandard(standardId, ifMatch);
    }

    // ===== 31 收费标准批量导入（FR-BILL-016）=====

    @PostMapping(value = "/charge-standards/import", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public BillingDtos.ChargeStandardImportBatchResponse importChargeStandards(
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        return service.importChargeStandards(file);
    }

    @GetMapping("/charge-standards/import/{batchId}")
    public BillingDtos.ChargeStandardImportBatchResponse getChargeStandardImportBatch(
            @PathVariable UUID batchId) {
        return service.getChargeStandardImportBatch(batchId);
    }

    @PostMapping("/charge-standards/import/{batchId}/confirm")
    public BillingDtos.ChargeStandardImportBatchResponse confirmChargeStandardImport(
            @PathVariable UUID batchId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        return service.confirmChargeStandardImport(batchId, idempotencyKey, ifMatch);
    }

    @PostMapping("/charge-standard-adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingDtos.ChargeStandardAdjustmentResponse createChargeStandardAdjustment(
            @Valid @RequestBody BillingDtos.ChargeStandardAdjustmentCreateRequest request) {
        return adjustmentService.createAdjustment(request);
    }

    @GetMapping("/charge-standard-adjustments")
    public BillingDtos.ChargeStandardAdjustmentPage listChargeStandardAdjustments(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return adjustmentService.listAdjustments(status, offset, limit);
    }

    @GetMapping("/charge-standard-adjustments/{adjustmentId}")
    public BillingDtos.ChargeStandardAdjustmentResponse getChargeStandardAdjustment(
            @PathVariable UUID adjustmentId) {
        return adjustmentService.getAdjustment(adjustmentId);
    }

    @GetMapping("/charge-standards/{standardId}/history")
    public BillingDtos.ChargeStandardHistoryPage getChargeStandardHistory(
            @PathVariable UUID standardId,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return adjustmentService.listHistory(standardId, offset, limit);
    }

    @PostMapping("/bills/preview")
    public BillingDtos.BillPreviewResponse previewBills(
            @Valid @RequestBody BillingDtos.BillPreviewRequest request) {
        return service.previewBills(request);
    }

    @PostMapping("/bills/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public List<BillingDtos.BillResponse> generateBills(
            @Valid @RequestBody BillingDtos.BillGenerateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return service.generateBills(request, idempotencyKey);
    }

    @GetMapping("/bills")
    public BillingDtos.BillPage listBills(
            @RequestParam(required = false) String feeType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID unitId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodStart,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodEnd,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listBills(feeType, status, unitId, periodStart, periodEnd, offset, limit);
    }

    @GetMapping("/bills/{billId}")
    public BillingDtos.BillDetailResponse getBill(@PathVariable UUID billId) {
        return service.getBill(billId);
    }

    @PostMapping("/bills/{billId}/cancel")
    public BillingDtos.BillResponse cancelBill(
            @PathVariable UUID billId,
            @Valid @RequestBody BillingDtos.BillCancelRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader("If-Match") String ifMatch) {
        return service.cancelBill(billId, request, idempotencyKey, ifMatch);
    }

    @PostMapping("/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingDtos.PaymentResponse registerPayment(
            @Valid @RequestBody BillingDtos.PaymentCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return service.registerPayment(request, idempotencyKey);
    }

    @GetMapping("/payments/{paymentId}")
    public BillingDtos.PaymentResponse getPayment(@PathVariable UUID paymentId) {
        return service.getPayment(paymentId);
    }

    @PostMapping("/payments/{paymentId}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingDtos.PaymentAdjustmentResponse createPaymentAdjustment(
            @PathVariable UUID paymentId,
            @Valid @RequestBody BillingDtos.PaymentAdjustmentCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return service.createPaymentAdjustment(paymentId, request, idempotencyKey);
    }

    @GetMapping("/billing/arrears")
    public BillingDtos.ArrearsPage listArrears(
            @RequestParam(required = false) String feeType,
            @RequestParam(required = false) UUID unitId,
            @RequestParam(required = false) UUID ownerAccountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodStart,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodEnd,
            @RequestParam(defaultValue = "0") @Min(0) int minArrearsDays,
            @RequestParam(required = false) @Min(0) Integer maxArrearsDays,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listArrears(feeType, unitId, ownerAccountId,
                periodStart, periodEnd, minArrearsDays, maxArrearsDays, offset, limit);
    }

    @GetMapping("/billing/stats/collection-rate")
    public BillingDtos.CollectionRateStats getCollectionRateStats(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodStart,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate periodEnd) {
        return service.collectionRate(periodStart, periodEnd);
    }

    @GetMapping("/billing/stats/trend")
    public BillingDtos.BillTrendResponse getBillTrend(
            @RequestParam(required = false) String startMonth,
            @RequestParam(required = false) String endMonth) {
        return service.billTrend(startMonth, endMonth);
    }

    @GetMapping("/owner/bills")
    public BillingDtos.OwnerBillPage listOwnerBills(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listOwnerBills(status, offset, limit);
    }

    @GetMapping("/owner/bills/{billId}")
    public BillingDtos.OwnerBillDetailResponse getOwnerBill(@PathVariable UUID billId) {
        return service.getOwnerBill(billId);
    }
}
