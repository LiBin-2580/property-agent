package com.propertyagent.server.workorder.controller;

import com.propertyagent.server.workorder.application.WorkOrderApplicationService;
import com.propertyagent.server.workorder.dto.WorkOrderDtos;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repair/work-orders")
public class RepairWorkOrderController {
    private final WorkOrderApplicationService service;
    public RepairWorkOrderController(WorkOrderApplicationService service) { this.service = service; }

    @GetMapping
    public WorkOrderDtos.RepairWorkOrderPage list(@RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) { return service.listRepairWorkOrders(status, offset, limit); }
    @GetMapping("/{workOrderId}")
    public WorkOrderDtos.RepairWorkOrderResponse get(@PathVariable UUID workOrderId) { return service.getRepairWorkOrder(workOrderId); }
    @PostMapping("/{workOrderId}/accept")
    public WorkOrderDtos.RepairWorkOrderResponse accept(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch) { return service.acceptWorkOrder(workOrderId, ifMatch); }
    @PostMapping("/{workOrderId}/reject")
    public WorkOrderDtos.RepairWorkOrderResponse reject(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch, @Valid @RequestBody WorkOrderDtos.RepairRejectRequest request) { return service.rejectAssignment(workOrderId, ifMatch, request); }
    @PostMapping("/{workOrderId}/progress")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkOrderDtos.RepairProgressResponse progress(@PathVariable UUID workOrderId, @Valid @RequestBody WorkOrderDtos.RepairProgressRequest request) { return service.addRepairProgress(workOrderId, request); }
    @PostMapping("/{workOrderId}/complete")
    public WorkOrderDtos.RepairWorkOrderResponse complete(@PathVariable UUID workOrderId, @RequestHeader("If-Match") String ifMatch, @Valid @RequestBody WorkOrderDtos.RepairCompleteRequest request) { return service.completeWorkOrder(workOrderId, ifMatch, request); }
    @PostMapping("/{workOrderId}/attachments")
    @ResponseStatus(HttpStatus.CREATED)
    public List<WorkOrderDtos.FileReference> uploadAttachments(@PathVariable UUID workOrderId,
            @RequestParam("files") List<MultipartFile> files) {
        return service.uploadRepairAttachments(workOrderId, files);
    }
}
