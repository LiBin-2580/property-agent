package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.api.TaskRuntimeStatusPort;
import com.propertyagent.server.operations.application.TaskQueryService;
import com.propertyagent.server.operations.dto.TaskDetailResponse;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
    private final TaskRuntimeStatusPort runtimeStatus;

    public TaskController(TaskQueryService taskQueryService, TaskRuntimeStatusPort runtimeStatus) {
        this.taskQueryService = taskQueryService;
        this.runtimeStatus = runtimeStatus;
    }

    @GetMapping("/{taskId}")
    public TaskDetailResponse getTask(@PathVariable UUID taskId) {
        return TaskDetailResponse.fromSnapshot(taskQueryService.getTask(taskId));
    }

    @GetMapping("/{taskId}/runtime-status")
    public ResponseEntity<TaskRuntimeStatusPort.RuntimeStatus> getRuntimeStatus(@PathVariable UUID taskId) {
        TenantContext scope = TenantContext.current();
        if (scope == null || scope.tenantId() == null || scope.communityId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "请登录后查看 Runtime 运行状态");
        }
        var authorized = taskQueryService.getTask(taskId, "AGENT_RUN");
        var result = runtimeStatus.read(new TaskRuntimeStatusPort.ReadRequest(
                authorized.id(), scope.tenantId(), scope.communityId(), authorized.type()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
