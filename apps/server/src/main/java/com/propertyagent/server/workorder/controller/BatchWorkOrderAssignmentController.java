package com.propertyagent.server.workorder.controller;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.workorder.application.BatchWorkOrderAssignmentService;
import com.propertyagent.server.workorder.dto.BatchWorkOrderAssignmentDtos;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** P016-B01-C03 批量派单 API。 */
@RestController
public class BatchWorkOrderAssignmentController {
    private final BatchWorkOrderAssignmentService batches;

    public BatchWorkOrderAssignmentController(BatchWorkOrderAssignmentService batches) {
        this.batches = batches;
    }

    @PostMapping("/api/v1/work-orders/batch-assignments")
    public ResponseEntity<?> assign(@RequestHeader("Idempotency-Key") String batchKey,
            @Valid @RequestBody BatchWorkOrderAssignmentDtos.Request request) {
        try {
            BatchWorkOrderAssignmentService.Registration registration = batches.register(batchKey, request);
            BatchWorkOrderAssignmentDtos.Response current = batches.get(registration.batchId());
            if (registration.created()) {
                return ResponseEntity.accepted().body(current);
            }
            if ("COMPLETED".equals(current.status())) return ResponseEntity.ok(current);
            return conflict("TASK_IN_PROGRESS", "批次正在处理中，请查询进度", registration.batchId());
        } catch (BatchWorkOrderAssignmentService.BatchAssignmentConflictException ex) {
            return conflict(ex.getCode(), ex.getMessage(), ex.getBatchId());
        } catch (BusinessException ex) {
            if ("IDEMPOTENCY_CONFLICT".equals(ex.getCode()) || "TASK_IN_PROGRESS".equals(ex.getCode())) {
                return conflict(ex.getCode(), ex.getMessage(), null);
            }
            throw ex;
        }
    }

    @GetMapping("/api/v1/work-order-assignment-batches/{batchId}")
    public BatchWorkOrderAssignmentDtos.Response get(@PathVariable UUID batchId) {
        return batches.get(batchId);
    }

    private ResponseEntity<BatchWorkOrderAssignmentDtos.ConflictProblem> conflict(String code, String detail, UUID batchId) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new BatchWorkOrderAssignmentDtos.ConflictProblem(
                "about:blank", "批量派单请求冲突", 409, detail, code, batchId));
    }
}
