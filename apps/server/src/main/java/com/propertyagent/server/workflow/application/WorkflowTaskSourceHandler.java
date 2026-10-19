package com.propertyagent.server.workflow.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskRetryCommand;
import com.propertyagent.server.operations.api.FailedTaskSourceHandler;
import com.propertyagent.server.operations.api.FailedTaskSourceType;
import com.propertyagent.server.operations.api.RetrySubmission;
import com.propertyagent.server.operations.api.SourceSnapshot;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import com.propertyagent.server.workflow.repository.WorkflowTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * WorkflowTask 失败来源适配器（M8-3c）。
 *
 * <p>实现 {@link FailedTaskSourceHandler}，由 operations 注入并按 sourceType 路由。
 * 提供真实 WorkflowTask 查询、重试和快照能力。
 * operations 不直查 workflow_task 表。</p>
 */
@Component
public class WorkflowTaskSourceHandler implements FailedTaskSourceHandler {

    private static final Logger log = LoggerFactory.getLogger(WorkflowTaskSourceHandler.class);

    private final WorkflowTaskRepository workflowTaskRepository;

    public WorkflowTaskSourceHandler(WorkflowTaskRepository workflowTaskRepository) {
        this.workflowTaskRepository = workflowTaskRepository;
    }

    @Override
    public FailedTaskSourceType sourceType() {
        return FailedTaskSourceType.WORKFLOW_TASK;
    }

    @Override
    public Optional<SourceSnapshot> findSource(UUID tenantId, UUID communityId, UUID sourceId) {
        return workflowTaskRepository.findById(sourceId)
                .filter(task -> task.getTenantId().equals(tenantId))
                .filter(task -> communityId.equals(task.getCommunityId()))
                .map(task -> new SourceSnapshot(
                        task.getId(),
                        task.getType(),
                        task.getStatus(),
                        0L, // WorkflowTask 无乐观锁 version
                        WorkflowTask.STATUS_FAILED.equals(task.getStatus()),
                        resolveBusinessDomain(task.getType()),
                        task.getCorrelationId()
                ));
    }

    @Override
    public RetrySubmission submitRetry(FailedTaskRetryCommand command) {
        // 1. 查找来源 WorkflowTask
        WorkflowTask source = workflowTaskRepository.findById(command.sourceId())
                .orElseThrow(() -> new IllegalStateException(
                        "WorkflowTask not found for retry: " + command.sourceId()));

        // 2. 校验来源仍为 FAILED
        if (!WorkflowTask.STATUS_FAILED.equals(source.getStatus())) {
            throw new IllegalStateException(
                    "WorkflowTask is not in FAILED status, cannot retry: status=" + source.getStatus());
        }

        // 3. 创建新 WorkflowTask（不复活旧任务）
        String retryBusinessKey = "failed-task:retry:" + command.failedTaskId()
                + ":v" + command.expectedVersion();

        WorkflowTask newTask = new WorkflowTask();
        newTask.setId(UUID.randomUUID());
        newTask.setTenantId(command.tenantId());
        newTask.setCommunityId(command.communityId());
        newTask.setType(source.getType());
        newTask.setPayload(source.getPayload());
        newTask.setPayloadVersion(source.getPayloadVersion());
        newTask.setBusinessKey(retryBusinessKey);
        newTask.setStatus(WorkflowTask.STATUS_PENDING);
        newTask.setAttempts(0);
        newTask.setMaxAttempts(source.getMaxAttempts() != null ? source.getMaxAttempts() : 10);
        newTask.setCorrelationId(source.getCorrelationId());
        newTask.setCreatedAt(java.time.Instant.now());
        newTask.setUpdatedAt(java.time.Instant.now());

        workflowTaskRepository.insert(newTask);

        log.info("workflow_task_retry_submitted sourceId={} newTaskId={} failedTaskId={}",
                command.sourceId(), newTask.getId(), command.failedTaskId());

        return new RetrySubmission(newTask.getId());
    }

    /**
     * 任务类型 → 业务域映射。
     */
    private static String resolveBusinessDomain(String taskType) {
        if (taskType == null) return AuditEventService.DOMAIN_OPERATIONS;
        return switch (taskType) {
            case "import_validate" -> AuditEventService.DOMAIN_PROPERTY;
            case "collection_daily_scan" -> AuditEventService.DOMAIN_COLLECTION;
            case "collection_reminder_batch" -> AuditEventService.DOMAIN_COLLECTION;
            default -> AuditEventService.DOMAIN_OPERATIONS;
        };
    }
}
