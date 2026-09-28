package com.propertyagent.server.workorder.controller;

import com.propertyagent.server.workorder.application.WorkOrderApplicationService;
import com.propertyagent.server.workorder.dto.WorkOrderDtos;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;

/**
 * 管理端工单端点（ROLE-001/002，/work-orders）。
 */
@RestController
@RequestMapping("/api/v1/work-orders")
@Validated
public class WorkOrderController {

    private final WorkOrderApplicationService service;

    public WorkOrderController(WorkOrderApplicationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Object> createWorkOrder(
            @Valid @RequestBody WorkOrderDtos.CreateWorkOrderRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        WorkOrderDtos.CreationResult result = service.createWorkOrder(request, idempotencyKey);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (result.replayed()) response.header("Idempotency-Replayed", "true");
        return response.body(result.response());
    }

    @GetMapping
    public WorkOrderDtos.WorkOrderPage listWorkOrders(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID unitId,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) UUID buildingId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listWorkOrders(status, riskLevel, buildingId, keyword, unitId, offset, limit);
    }

    @GetMapping("/statistics")
    public WorkOrderDtos.WorkOrderStatistics getWorkOrderStatistics() {
        return service.getWorkOrderStatistics();
    }

    @GetMapping("/{workOrderId}")
    public WorkOrderDtos.WorkOrderDetailResponse getWorkOrder(@PathVariable UUID workOrderId) {
        return service.getWorkOrder(workOrderId);
    }

    @PostMapping("/{workOrderId}/attachments")
    @ResponseStatus(HttpStatus.CREATED)
    public List<WorkOrderDtos.FileReference> uploadAttachments(@PathVariable UUID workOrderId,
            @RequestParam("files") List<MultipartFile> files) {
        return service.uploadStaffAttachments(workOrderId, files);
    }

    @PostMapping("/{workOrderId}/cancel")
    public WorkOrderDtos.WorkOrderResponse cancel(@PathVariable UUID workOrderId,
            @RequestHeader("If-Match") String ifMatch, @Valid @RequestBody WorkOrderDtos.CancelWorkOrderRequest request) {
        return service.cancelWorkOrder(workOrderId, ifMatch, request);
    }

    @PostMapping("/{workOrderId}/reject")
    public WorkOrderDtos.WorkOrderResponse reject(@PathVariable UUID workOrderId,
            @RequestHeader("If-Match") String ifMatch, @Valid @RequestBody WorkOrderDtos.RejectWorkOrderRequest request) {
        return service.rejectWorkOrder(workOrderId, ifMatch, request);
    }

    @PutMapping("/{workOrderId}/expected-completion")
    public WorkOrderDtos.WorkOrderResponse expectedCompletion(@PathVariable UUID workOrderId,
            @RequestHeader("If-Match") String ifMatch, @Valid @RequestBody WorkOrderDtos.ExpectedCompletionRequest request) {
        return service.setExpectedCompletion(workOrderId, ifMatch, request);
    }
    @GetMapping("/{workOrderId}/timeout-settings")
    public WorkOrderDtos.TimeoutSettingsResponse timeoutSettings(@PathVariable UUID workOrderId) { return service.getTimeoutSettings(workOrderId); }
    @PutMapping("/{workOrderId}/timeout-settings")
    public WorkOrderDtos.TimeoutSettingsResponse updateTimeoutSettings(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch, @Valid @RequestBody WorkOrderDtos.TimeoutSettingsRequest request) { return service.updateTimeoutSettings(workOrderId, ifMatch, request); }

    @PostMapping("/{workOrderId}/assignments")
    public ResponseEntity<Object> assign(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody WorkOrderDtos.AssignmentRequest request) {
        if (key == null || key.isBlank() || key.length() > 64) throw new com.propertyagent.server.shared.BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "Idempotency-Key 必填且不超过 64 字符");
        WorkOrderDtos.AssignmentCommandResult result = service.assignWorkOrder(workOrderId, ifMatch, key, request);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.payload() instanceof WorkOrderDtos.AssignmentDeferredResponse ? HttpStatus.ACCEPTED : HttpStatus.OK);
        if (result.replayed()) response.header("Idempotency-Replayed", "true");
        return response.body(result.payload());
    }

    @PostMapping("/{workOrderId}/inspection")
    public WorkOrderDtos.WorkOrderResponse inspection(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch,
            @Valid @RequestBody WorkOrderDtos.InspectionRequest request) { return service.inspectWorkOrder(workOrderId, ifMatch, request); }

    @PostMapping("/{workOrderId}/confirm-reopen")
    public WorkOrderDtos.WorkOrderResponse confirmReopen(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch,
            @Valid @RequestBody WorkOrderDtos.ConfirmWorkOrderReopenRequest request) { return service.confirmWorkOrderReopen(workOrderId, ifMatch, request); }

}
