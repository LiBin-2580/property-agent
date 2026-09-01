package com.propertyagent.server.collection.controller;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 催缴任务 REST 控制器（PAGE-COL-001）。
 */
@RestController
@RequestMapping("/api/v1/collection-tasks")
public class CollectionTaskController {

    private final CollectionTaskService service;

    public CollectionTaskController(CollectionTaskService service) {
        this.service = service;
    }

    @GetMapping
    public CollectionTaskService.CollectionTaskPage list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID unitId,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        return service.list(status, unitId, offset, Math.min(limit, 100));
    }

    @GetMapping("/{taskId}")
    public CollectionTaskService.CollectionTaskDetail get(@PathVariable UUID taskId) {
        return service.getDetail(taskId);
    }

    @GetMapping("/{taskId}/reminders")
    public java.util.List<CollectionTaskService.ReminderBrief> listReminders(@PathVariable UUID taskId) {
        return service.getDetail(taskId).reminders();
    }
}
