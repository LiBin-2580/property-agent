package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.FailedTaskQueryService;
import com.propertyagent.server.operations.application.FailedTaskRetryService;
import com.propertyagent.server.operations.application.FailedTaskTakeoverService;
import com.propertyagent.server.operations.dto.FailedTaskPage;
import com.propertyagent.server.operations.dto.FailedTaskResponse;
import com.propertyagent.server.operations.dto.FailedTaskRetryResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.util.UUID;

/**
 * 失败任务端点（M8-3d/e/f）。
 *
 * <p>角色门禁见 SecurityConfig（ROLE-001/002/003）。
 * 角色域裁剪在 Service 层执行。</p>
 */
@RestController
@RequestMapping("/api/v1/failed-tasks")
public class FailedTaskController {

    private final FailedTaskQueryService queryService;
    private final FailedTaskTakeoverService takeoverService;
    private final FailedTaskRetryService retryService;

    public FailedTaskController(FailedTaskQueryService queryService,
                                 FailedTaskTakeoverService takeoverService,
                                 FailedTaskRetryService retryService) {
        this.queryService = queryService;
        this.takeoverService = takeoverService;
        this.retryService = retryService;
    }

    @GetMapping
    public FailedTaskPage listFailedTasks(
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) Boolean retryable) {
        return queryService.list(retryable, offset, limit);
    }

    @PostMapping("/{taskId}/takeover")
    public FailedTaskResponse takeoverFailedTask(
            @PathVariable UUID taskId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader("If-Match") String ifMatch) {
        return takeoverService.takeover(taskId, idempotencyKey, ifMatch, null);
    }

    @PostMapping("/{taskId}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public FailedTaskRetryResponse retryFailedTask(
            @PathVariable UUID taskId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader("If-Match") String ifMatch) {
        return retryService.retry(taskId, idempotencyKey, ifMatch);
    }
}
