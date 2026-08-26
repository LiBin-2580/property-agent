package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.FailedTaskService;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * FailedTaskService 实现（M4-3，假设 6）。
 *
 * <p>先 findByTaskId 幂等查重 → 不存在则 insert（唯一约束兜底）。</p>
 */
@Service
public class FailedTaskServiceImpl implements FailedTaskService {

    private static final Logger log = LoggerFactory.getLogger(FailedTaskServiceImpl.class);

    private final FailedTaskRepository failedTaskRepository;

    public FailedTaskServiceImpl(FailedTaskRepository failedTaskRepository) {
        this.failedTaskRepository = failedTaskRepository;
    }

    @Override
    @Transactional
    public UUID register(UUID tenantId, UUID communityId, UUID taskId, String taskType,
                         int attempts, int maxAttempts, boolean retryable,
                         String lastErrorCode, String lastErrorMessage, String correlationId) {
        // 幂等查重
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

        log.info("failed_task_registered id={} taskId={} taskType={} tenantId={}",
                failedTask.getId(), taskId, taskType, tenantId);
        return failedTask.getId();
    }
}
