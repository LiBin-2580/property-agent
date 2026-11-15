package com.propertyagent.server.collection.controller;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.application.CollectionReminderSkipService;
import com.propertyagent.server.collection.application.CollectionTaskCreationService;
import com.propertyagent.server.collection.application.CollectionTaskExportService;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 催缴任务 REST 控制器（PAGE-COL-001）。
 */
@RestController
@RequestMapping("/api/v1/collection-tasks")
public class CollectionTaskController {

    private final CollectionTaskService service;
    private final CollectionReminderSkipService skipService;
    private final CollectionTaskCreationService creationService;
    private final CollectionTaskExportService exportService;

    public CollectionTaskController(CollectionTaskService service, CollectionReminderSkipService skipService,
            CollectionTaskCreationService creationService, CollectionTaskExportService exportService) {
        this.service = service;
        this.skipService = skipService;
        this.creationService = creationService;
        this.exportService = exportService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionTaskService.CollectionTaskDetail create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CollectionDtos.CollectionTaskCreateRequest request) {
        return creationService.create(request.billId(), idempotencyKey);
    }

    /** 28 催缴数据导出（FR-COL-015）：完整 CSV 一次性返回，服务端不留存副本。 */
    @PostMapping(value = "/export", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> export(@RequestBody CollectionDtos.CollectionTaskExportRequest request) {
        CollectionTaskExportService.ExportFile file = exportService.export(request);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .header("Cache-Control", "no-store")
                .header("Content-Disposition", "attachment; filename=\"" + file.filename() + "\"")
                .body(file.csv());
    }

    @GetMapping
    public CollectionTaskService.CollectionTaskPage list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID unitId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        return service.list(status, unitId, createdFrom, createdTo, keyword, offset, limit);
    }

    @GetMapping("/{taskId}")
    public CollectionTaskService.CollectionTaskDetail get(@PathVariable UUID taskId) {
        return service.getDetail(taskId);
    }

    @GetMapping("/{taskId}/reminders")
    public java.util.List<CollectionTaskService.ReminderBrief> listReminders(@PathVariable UUID taskId) {
        return service.getDetail(taskId).reminders();
    }

    @PostMapping("/{taskId}/reminders/{reminderId}/skip")
    public CollectionDtos.ReminderRecord skipReminder(@PathVariable UUID taskId, @PathVariable UUID reminderId,
            @Valid @RequestBody CollectionDtos.ReminderSkipRequest request) {
        return skipService.skip(taskId, reminderId, request.reason());
    }

    @GetMapping("/{taskId}/reminder-records")
    public CollectionTaskService.ReminderPage queryReminderRecords(
            @PathVariable UUID taskId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        return service.queryReminders(taskId, status, createdFrom, createdTo, offset, limit);
    }
}
