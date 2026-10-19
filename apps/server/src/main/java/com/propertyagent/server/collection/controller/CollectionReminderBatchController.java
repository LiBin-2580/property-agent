package com.propertyagent.server.collection.controller;

import com.propertyagent.server.collection.application.CollectionReminderBatchService;
import com.propertyagent.server.collection.dto.CollectionReminderBatchDtos;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/collection-reminder-batches")
public class CollectionReminderBatchController {
    private final CollectionReminderBatchService service;

    public CollectionReminderBatchController(CollectionReminderBatchService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<CollectionReminderBatchDtos.Batch> submit(
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) CollectionReminderBatchDtos.SubmitRequest request) {
        CollectionReminderBatchDtos.Submission result = service.submit(request, key);
        return accepted(result);
    }

    @GetMapping
    public ResponseEntity<List<CollectionReminderBatchDtos.Summary>> listRecent() {
        return ResponseEntity.ok(service.listRecent());
    }

    @GetMapping("/{batchId}")
    public ResponseEntity<CollectionReminderBatchDtos.Batch> get(@PathVariable UUID batchId) {
        return ResponseEntity.ok(service.get(batchId));
    }

    @PostMapping("/{batchId}/retry")
    public ResponseEntity<CollectionReminderBatchDtos.Batch> retry(
            @PathVariable UUID batchId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return accepted(service.retry(batchId, key));
    }

    private ResponseEntity<CollectionReminderBatchDtos.Batch> accepted(
            CollectionReminderBatchDtos.Submission result) {
        ResponseEntity.BodyBuilder response = ResponseEntity.accepted();
        if (result.replayed()) response.header("Idempotency-Replayed", "true");
        return response.body(result.batch());
    }
}
