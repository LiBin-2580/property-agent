package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskRetryResultService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * 失败任务重试结果回写实现（M8-3f）。
 *
 * <p>由来源模块（agentbridge/workflow）调用，通知重试最终结果。
 * 条件更新：failedTaskId + retryTaskId + 状态为 RETRY_SUBMITTED。
 * 重复或过期回调不得覆盖当前状态。</p>
 */
@Service
public class FailedTaskRetryResultServiceImpl implements FailedTaskRetryResultService {

    private static final Logger log = LoggerFactory.getLogger(FailedTaskRetryResultServiceImpl.class);

    private final FailedTaskRepository failedTaskRepository;
    private final ApplicationEventPublisher eventPublisher;

    public FailedTaskRetryResultServiceImpl(FailedTaskRepository failedTaskRepository,
                                             ApplicationEventPublisher eventPublisher) {
        this.failedTaskRepository = failedTaskRepository;
        this.eventPublisher = eventPublisher;
    }

    @Override
    @Transactional
    public void recovered(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId) {
        // 先查 failedTask 获取真实 businessDomain/correlationId
        FailedTask ft = failedTaskRepository.findById(tenantId, communityId, failedTaskId).orElse(null);
        if (ft == null) {
            log.info("recovered_noop failedTaskId={} retryTaskId={} reason=not_found", failedTaskId, retryTaskId);
            return;
        }

        int rows = failedTaskRepository.writeRecovered(tenantId, communityId, failedTaskId, retryTaskId);
        if (rows == 0) {
            log.info("recovered_noop failedTaskId={} retryTaskId={} reason=condition_not_met",
                    failedTaskId, retryTaskId);
            return;
        }

        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                tenantId, communityId,
                Instant.now(),
                ft.getBusinessDomain(),
                AuditEventService.ACTOR_SYSTEM,
                null, null, null,
                "FAILED_TASK_RECOVERED", null,
                "failed_task", failedTaskId,
                FailedTask.STATUS_RETRY_SUBMITTED, FailedTask.STATUS_RECOVERED,
                AuditEventService.RESULT_SUCCESS,
                null, ft.getCorrelationId(),
                Map.of("retryTaskId", retryTaskId.toString())));

        log.info("recovered failedTaskId={} retryTaskId={}", failedTaskId, retryTaskId);
    }

    @Override
    @Transactional
    public void failed(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                       String errorCode, String errorMessage) {
        writeFailure(tenantId, communityId, failedTaskId, retryTaskId,
                errorCode, errorMessage, true);
    }

    @Override
    @Transactional
    public void failedNonRetryable(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                                   String errorCode, String errorMessage) {
        writeFailure(tenantId, communityId, failedTaskId, retryTaskId,
                errorCode, errorMessage, false);
    }

    private void writeFailure(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                              String errorCode, String errorMessage, boolean retryableAfterFailure) {
        // 先查 failedTask 获取真实 businessDomain/correlationId
        FailedTask ft = failedTaskRepository.findById(tenantId, communityId, failedTaskId).orElse(null);
        if (ft == null) {
            log.info("failed_noop failedTaskId={} retryTaskId={} reason=not_found", failedTaskId, retryTaskId);
            return;
        }

        int rows = failedTaskRepository.writeFailed(tenantId, communityId, failedTaskId, retryTaskId,
                errorCode, errorMessage, retryableAfterFailure);
        if (rows == 0) {
            log.info("failed_noop failedTaskId={} retryTaskId={} reason=condition_not_met",
                    failedTaskId, retryTaskId);
            return;
        }

        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                tenantId, communityId,
                Instant.now(),
                ft.getBusinessDomain(),
                AuditEventService.ACTOR_SYSTEM,
                null, null, null,
                "FAILED_TASK_RETRY_FAILED", null,
                "failed_task", failedTaskId,
                FailedTask.STATUS_RETRY_SUBMITTED, FailedTask.STATUS_FAILED,
                AuditEventService.RESULT_FAILURE,
                errorCode, ft.getCorrelationId(),
                Map.of("retryTaskId", retryTaskId.toString(),
                        "errorCode", errorCode != null ? errorCode : "")));

        log.info("retry_failed failedTaskId={} retryTaskId={} errorCode={}",
                failedTaskId, retryTaskId, errorCode);
    }
}
