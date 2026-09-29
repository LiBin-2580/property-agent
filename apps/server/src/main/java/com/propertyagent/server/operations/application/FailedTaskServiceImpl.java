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
 * <p>注册使用 INSERT ON CONFLICT DO NOTHING（不 check-first）。
 * 接受可信 businessDomain 和 sourceType。</p>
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
    public UUID register(UUID tenantId, UUID communityId,
                         String sourceType, UUID sourceId,
                         String taskType,
                         int attempts, int maxAttempts, boolean retryable,
                         String lastErrorCode, String lastErrorMessage, String correlationId,
                         String businessDomain, int manualRetryLimit) {
        Instant now = Instant.now();

        FailedTask failedTask = new FailedTask();
        failedTask.setId(UUID.randomUUID());
        failedTask.setTenantId(tenantId);
        failedTask.setCommunityId(communityId);
        failedTask.setSourceId(sourceId);
        failedTask.setSourceType(sourceType);
        failedTask.setTaskType(taskType);
        failedTask.setBusinessDomain(businessDomain);
        failedTask.setStatus(FailedTask.STATUS_FAILED);
        failedTask.setAttempts(attempts);
        failedTask.setMaxAttempts(maxAttempts);
        failedTask.setManualRetryCount(0);
        failedTask.setManualRetryLimit(manualRetryLimit);
        failedTask.setRetryable(retryable);
        failedTask.setLastErrorCode(lastErrorCode);
        failedTask.setLastErrorMessage(lastErrorMessage);
        failedTask.setCorrelationId(correlationId);
        failedTask.setVersion(0L);
        failedTask.setCreatedAt(now);
        failedTask.setUpdatedAt(now);

        UUID resultId = failedTaskRepository.registerIdempotent(failedTask);

        if (resultId.equals(failedTask.getId())) {
            eventPublisher.publishEvent(new OperationsEvent(
                    UUID.randomUUID(),
                    tenantId, communityId,
                    now,
                    businessDomain,
                    AuditEventService.ACTOR_SYSTEM,
                    null, "系统任务调度",
                    null,
                    "FAILED_TASK_REGISTERED", null,
                    "failed_task", resultId,
                    null, FailedTask.STATUS_FAILED,
                    AuditEventService.RESULT_SUCCESS,
                    lastErrorCode, correlationId, null));
            log.info("failed_task_registered id={} sourceId={} sourceType={} taskType={} tenantId={}",
                    resultId, sourceId, sourceType, taskType, tenantId);
        } else {
            log.info("failed_task_already_registered tenantId={} sourceId={} existingId={}",
                    tenantId, sourceId, resultId);
        }

        return resultId;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FailedTaskRef> findSubmittedByRetryTaskId(UUID retryTaskId) {
        return failedTaskRepository.findByRetryTaskId(retryTaskId)
                .map(ft -> new FailedTaskRef(ft.getId(), ft.getTenantId(), ft.getCommunityId()));
    }
}
