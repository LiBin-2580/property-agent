package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.TaskQueryService;
import com.propertyagent.server.operations.dto.TaskDetailResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 统一任务详情端点（M8-4c，GET /tasks/{taskId}）。
 *
 * <p>通过 TaskQueryPort SPI 路由到正确的来源模块。
 * 角色门禁见 SecurityConfig。</p>
 */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final TaskQueryService taskQueryService;

    public TaskController(TaskQueryService taskQueryService) {
        this.taskQueryService = taskQueryService;
    }

    @GetMapping("/{taskId}")
    public TaskDetailResponse getTask(@PathVariable UUID taskId) {
        return TaskDetailResponse.fromSnapshot(taskQueryService.getTask(taskId));
    }
}
