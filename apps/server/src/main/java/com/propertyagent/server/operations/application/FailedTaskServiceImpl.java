package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * FailedTaskService 实现。
 *
 * <p>M8-1 Review follow-up round 3：接受可信 businessDomain，
 * 无默认 OPERATIONS 兼容重载。</p>
 */
@Service
public class FailedTaskServiceImpl implements FailedTaskService {

    private static final Logger log = LoggerFactory.getLogger(FailedTaskServiceImpl.class);

    private final FailedTaskRepository failedTaskRepository;
    private final ApplicationEventPublisher eventPublisher;

    public FailedTaskServiceImpl(FailedTaskRepository failedTaskRepository,
                                  ApplicationEventPublisher eventPublisher) {
        this.failedTaskRepository = failedTaskRepository;
        this.eventPublisher = eventPublisher;
    }

    @Override
    @Transactional
    public UUID register(UUID tenantId, UUID communityId, UUID taskId, String taskType,
                         int attempts, int maxAttempts, boolean retryable,
                         String lastErrorCode, String lastErrorMessage, String correlationId,
                         String businessDomain) {
        Optional<FailedTask> existing = failedTaskRepository.findByTaskId(tenantId, taskId);
        if (existing.isPresent()) {
            log.info("failed_task_already_registered tenantId={} taskId={} existingId={}",
                    tenantId, taskId, existing.get().getId());
            return existing.get().getId();
        }

        FailedTask failedTask = new FailedTask();
        failedTask.setId(UUID.randomUUID());
        failedTask.setTenantId(tenantId);
        failedTask.setCommunityId(communityId);
        failedTask.setTaskId(taskId);
        failedTask.setTaskType(taskType);
        failedTask.setStatus(FailedTask.STATUS_FAILED);
        failedTask.setAttempts(attempts);
        failedTask.setMaxAttempts(maxAttempts);
        failedTask.setRetryable(retryable);
        failedTask.setLastErrorCode(lastErrorCode);
        failedTask.setLastErrorMessage(lastErrorMessage);
        failedTask.setCorrelationId(correlationId);
        failedTask.setCreatedAt(Instant.now());
        failedTask.setUpdatedAt(Instant.now());

        failedTaskRepository.insert(failedTask);

        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                tenantId, communityId,
                Instant.now(),
                businessDomain,
                AuditEventService.ACTOR_SYSTEM,
                null, "系统任务调度",
                null,
                "FAILED_TASK_REGISTERED", null,
                "failed_task", failedTask.getId(),
                null, FailedTask.STATUS_FAILED,
                AuditEventService.RESULT_SUCCESS,
                lastErrorCode, correlationId, null));

        log.info("failed_task_registered id={} taskId={} taskType={} tenantId={}",
                failedTask.getId(), taskId, taskType, tenantId);
        return failedTask.getId();
    }
}
