package com.propertyagent.server.workflow.application;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import com.propertyagent.server.workflow.api.TaskQueryService;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import com.propertyagent.server.workflow.repository.WorkflowTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 异步任务应用服务（P003 决策 2 最小集，System Design §10.3）。
 *
 * <p>{@link #enqueue} 必须在业务事务内调用：任务与业务事实同事务写入，
 * 事务提交后 WorkerDispatcher 才可能领取（Outbox 模式，ADR-010）；
 * tenant/community 取自当前可信上下文，Worker 执行时据此重建 RLS 上下文
 * （P003-M2-3 发现 4）。</p>
 */
@Service
public class WorkflowTaskApplicationService implements TaskEnqueueService, TaskQueryService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowTaskApplicationService.class);

    /** 载荷版本（任务表 payload_version，后续结构调整时递增）。 */
    private static final String PAYLOAD_VERSION = "v1";

    private final WorkflowTaskRepository taskRepository;

    public WorkflowTaskApplicationService(WorkflowTaskRepository taskRepository) {
        this.taskRepository = taskRepository;
    }

    @Override
    @Transactional
    public UUID enqueue(String type, String payloadJson, String businessKey) {
        return enqueueAt(type, payloadJson, businessKey, Instant.now());
    }

    @Override
    @Transactional
    public UUID enqueueAt(String type, String payloadJson, String businessKey, Instant availableAt) {
        return enqueueWithAttemptsAt(type, payloadJson, businessKey, availableAt, 10);
    }

    @Override
    @Transactional
    public UUID enqueueWithAttempts(String type, String payloadJson, String businessKey, int maxAttempts) {
        return enqueueWithAttemptsAt(type, payloadJson, businessKey, Instant.now(), maxAttempts);
    }

    private UUID enqueueWithAttemptsAt(String type, String payloadJson, String businessKey,
                                        Instant availableAt, int maxAttempts) {
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalArgumentException("任务最大尝试次数必须为 1–10");
        }
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        WorkflowTask task = new WorkflowTask();
        task.setId(UUID.randomUUID());
        task.setTenantId(ctx.tenantId());
        task.setCommunityId(ctx.communityId());
        task.setType(type);
        task.setPayload(payloadJson);
        task.setPayloadVersion(PAYLOAD_VERSION);
        task.setBusinessKey(businessKey);
        task.setStatus(WorkflowTask.STATUS_PENDING);
        task.setAttempts(0);
        task.setAvailableAt(availableAt);
        task.setMaxAttempts(maxAttempts);
        task.setCorrelationId(businessKey);
        task.setCreatedBy(ctx.operatorId());
        task.setCreatedAt(Instant.now());
        task.setUpdatedBy(ctx.operatorId());
        task.setUpdatedAt(Instant.now());
        taskRepository.insert(task);
        log.info("登记异步任务 taskId={} type={} businessKey={} tenantId={}",
                task.getId(), type, businessKey, ctx.tenantId());
        return task.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TaskBrief> findLatestByBusinessKey(UUID tenantId, String businessKey) {
        return taskRepository.findByBusinessKey(businessKey)
                .filter(t -> t.getTenantId().equals(tenantId))
                .map(t -> new TaskBrief(t.getId(), t.getType(), t.getStatus()));
    }
}
