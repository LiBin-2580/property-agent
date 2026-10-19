package com.propertyagent.server.workflow.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.TaskQueryPort;
import com.propertyagent.server.operations.api.TaskSnapshot;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import com.propertyagent.server.workflow.repository.WorkflowTaskRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * WorkflowTask 任务查询端口实现（M8-4c）。
 *
 * <p>operations 通过 TaskQueryPort 查询 WorkflowTask 脱敏快照，
 * 不直查 workflow_task 表。</p>
 */
@Component
public class WorkflowTaskQueryPort implements TaskQueryPort {

    private final WorkflowTaskRepository workflowTaskRepository;

    public WorkflowTaskQueryPort(WorkflowTaskRepository workflowTaskRepository) {
        this.workflowTaskRepository = workflowTaskRepository;
    }

    @Override
    public String sourceType() {
        return "WORKFLOW_TASK";
    }

    @Override
    public Optional<TaskSnapshot> findById(UUID tenantId, UUID communityId, UUID taskId) {
        return workflowTaskRepository.findById(taskId)
                .filter(task -> task.getTenantId().equals(tenantId))
                .filter(task -> communityId.equals(task.getCommunityId()))
                .map(task -> new TaskSnapshot(
                        task.getId(),
                        "WORKFLOW_TASK",
                        task.getType(),
                        task.getStatus(),
                        resolveBusinessDomain(task.getType()),
                        null, java.util.Set.of(), // assignedRepairerId, ownerAccountIds
                        task.getAttempts() != null ? task.getAttempts() : 0,
                        sanitizeError(task.getLastError()),
                        null,
                        task.getCorrelationId(),
                        null,
                        task.getCreatedAt(),
                        isTerminal(task.getStatus()) ? task.getCompletedAt() : null
                ));
    }

    private static String resolveBusinessDomain(String taskType) {
        if (taskType == null) return AuditEventService.DOMAIN_OPERATIONS;
        return switch (taskType) {
            case "import_validate" -> AuditEventService.DOMAIN_PROPERTY;
            case "collection_daily_scan" -> AuditEventService.DOMAIN_COLLECTION;
            case "collection_reminder_batch" -> AuditEventService.DOMAIN_COLLECTION;
            default -> AuditEventService.DOMAIN_OPERATIONS;
        };
    }

    private static String sanitizeError(String error) {
        if (error == null) return null;
        return error.length() > 500 ? error.substring(0, 500) + "..." : error;
    }

    private static boolean isTerminal(String status) {
        return WorkflowTask.STATUS_SUCCEEDED.equals(status)
                || WorkflowTask.STATUS_FAILED.equals(status)
                || WorkflowTask.STATUS_CANCELLED.equals(status);
    }
}
