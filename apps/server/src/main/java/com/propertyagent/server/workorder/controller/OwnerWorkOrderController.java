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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.List;
import java.util.UUID;

/**
 * 业主端工单端点（ROLE-005，/owner/work-orders）。
 */
@RestController
@RequestMapping("/api/v1/owner/work-orders")
@Validated
public class OwnerWorkOrderController {

    private final WorkOrderApplicationService service;

    public OwnerWorkOrderController(WorkOrderApplicationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Object> createOwnerWorkOrder(
            @Valid @RequestBody WorkOrderDtos.CreateOwnerWorkOrderRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        WorkOrderDtos.CreationResult result = service.createOwnerWorkOrder(request, idempotencyKey);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (result.replayed()) response.header("Idempotency-Replayed", "true");
        return response.body(result.response());
    }

    @GetMapping
    public WorkOrderDtos.OwnerWorkOrderPage listOwnerWorkOrders(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return service.listOwnerWorkOrders(status, offset, limit);
    }

    @GetMapping("/{workOrderId}")
    public WorkOrderDtos.OwnerWorkOrderDetailResponse getOwnerWorkOrder(@PathVariable UUID workOrderId) {
        return service.getOwnerWorkOrder(workOrderId);
    }

    @PostMapping("/{workOrderId}/attachments")
    @ResponseStatus(HttpStatus.CREATED)
    public List<WorkOrderDtos.FileReference> uploadAttachment(
            @PathVariable UUID workOrderId,
            @RequestParam("files") List<MultipartFile> files) {
        return service.uploadOwnerAttachments(workOrderId, files);
    }

    @PostMapping("/{workOrderId}/attachments/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void completeAttachments(@PathVariable UUID workOrderId,
            @Valid @RequestBody WorkOrderDtos.CompleteOwnerAttachmentsRequest request) {
        service.completeOwnerAttachments(workOrderId, request.attachmentIds());
    }

    @PostMapping("/{workOrderId}/feedback")
    public WorkOrderDtos.OwnerWorkOrderResponse feedback(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch,
            @Valid @RequestBody WorkOrderDtos.OwnerFeedbackRequest request) { return service.submitOwnerFeedback(workOrderId, ifMatch, request); }

    @PostMapping("/{workOrderId}/cancel-request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public WorkOrderDtos.OwnerWorkOrderResponse requestCancellation(
            @PathVariable UUID workOrderId,
            @RequestHeader("If-Match") String ifMatch,
            @Valid @RequestBody WorkOrderDtos.OwnerCancelRequest request) {
        return service.requestOwnerCancellation(workOrderId, ifMatch, request);
    }
}
