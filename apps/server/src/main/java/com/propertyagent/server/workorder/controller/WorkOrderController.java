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
}
