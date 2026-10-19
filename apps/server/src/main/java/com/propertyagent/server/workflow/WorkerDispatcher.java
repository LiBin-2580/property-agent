package com.propertyagent.server.workflow;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskRetryResultService;
import com.propertyagent.server.operations.api.FailedTaskService;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskHandler;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import com.propertyagent.server.workflow.repository.WorkflowTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 任务领取与执行调度（System Design §10.1，P003 决策 2 最小集）。
 *
 * <p>固定频率轮询（{@code @Scheduled fixedDelay}，M2 无独立调度框架）：
 * {@code FOR UPDATE SKIP LOCKED} 领取 PENDING 或租约过期 RUNNING 任务
 * （at-least-once），按任务 type 路由到业务模块实现的 {@link TaskHandler}。
 * 执行前用任务记录重建 RLS 租户上下文（P003-M2-3 发现 4：Worker 无 HTTP
 * Session，必须手动 set_config，否则 FORCE RLS 下查询 0 行或 GUC 空串崩溃）。
 * 失败标记 FAILED 并记录错误（最小集无退避，M5 建立定时/退避框架）。</p>
 */
@Component
public class WorkerDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WorkerDispatcher.class);

    /** 单批领取上限。 */
    private static final int CLAIM_LIMIT = 10;

    /** 租约时长（RUNNING 任务崩溃后过期可重领）。 */
    private static final java.time.Duration LEASE_DURATION = java.time.Duration.ofSeconds(30);

    private final WorkflowTaskRepository taskRepository;
    private final Map<String, TaskHandler> handlers;
    private final FailedTaskService failedTaskService;
    private final FailedTaskRetryResultService retryResultService;
    private final TransactionTemplate transactionTemplate;
    private final boolean schedulingEnabled;

    public WorkerDispatcher(WorkflowTaskRepository taskRepository, List<TaskHandler> handlerBeans,
                            FailedTaskService failedTaskService,
                            FailedTaskRetryResultService retryResultService,
                            PlatformTransactionManager transactionManager,
                            @Value("${app.background-dispatchers.scheduling-enabled:true}") boolean schedulingEnabled) {
        this.taskRepository = taskRepository;
        this.failedTaskService = failedTaskService;
        this.retryResultService = retryResultService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.schedulingEnabled = schedulingEnabled;
        // 按 TaskHandler.type() 建路由表（bean 名不可靠，P003-M2-3 发现 9）
        this.handlers = handlerBeans.stream()
                .collect(java.util.stream.Collectors.toMap(TaskHandler::type, h -> h));
    }

    /** 固定频率轮询入口（Spring 调度，fixedDelay 2 秒；M2 最小集，无任务时轻量返回）。 */
    public void poll() {
        try {
            Instant now = Instant.now();
            List<WorkflowTask> claimed = taskRepository.claim(CLAIM_LIMIT, now, now.plus(LEASE_DURATION));
            for (WorkflowTask task : claimed) {
                execute(task);
            }
        } catch (Exception ex) {
            log.error("任务领取轮询失败", ex);
        }
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 2000)
    public void scheduledPoll() { if (schedulingEnabled) poll(); }

    private void execute(WorkflowTask task) {
        // 重建租户上下文（RLS 注入依赖 SecurityContextHolder，见 TenantSqlInterceptor）
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                "worker-" + task.getId(), null, java.util.List.of());
        authentication.setDetails(new TenantContext(task.getTenantId(), task.getCommunityId(), null));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            TaskHandler handler = handlers.get(task.getType());
            if (handler == null) {
                finalizeFailure(task, "无对应 TaskHandler：type=" + task.getType());
                return;
            }
            log.info("执行任务 taskId={} type={} businessKey={}",
                    task.getId(), task.getType(), task.getBusinessKey());
            // 曾在终态事务失败的任务只补记终态，不重新执行已有副作用。
            if (task.getAttempts() != null && task.getMaxAttempts() != null
                    && task.getAttempts() >= task.getMaxAttempts()) {
                if (handler.completedAfterExhaustion(task.getPayload())) {
                    finalizeSuccess(task);
                } else {
                    finalizeFailure(task, "TASK_ATTEMPTS_EXHAUSTED");
                }
                return;
            }
            try {
                handler.handle(task.getPayload());
            } catch (Exception ex) {
                log.error("任务执行失败 taskId={} type={}", task.getId(), task.getType(), ex);
                finalizeFailure(task, ex.getMessage());
                return;
            }
            finalizeSuccess(task);
            log.info("任务成功 taskId={} type={}", task.getId(), task.getType());
        } catch (Exception ex) {
            log.error("任务终态写回失败 taskId={} type={}，保留 RUNNING 供下次 poll 重试",
                    task.getId(), task.getType(), ex);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void finalizeSuccess(WorkflowTask task) {
        transactionTemplate.executeWithoutResult(status -> {
            int rows = taskRepository.markSucceeded(task.getId(), Instant.now());
            if (rows == 0) {
                return;
            }
            writeBackRetryResult(task, true, null);
        });
    }

    private void finalizeFailure(WorkflowTask task, String error) {
        transactionTemplate.executeWithoutResult(status -> {
            int rows = taskRepository.markFailed(
                    task.getId(), error == null ? "未知错误" : error, Instant.now());
            if (rows == 0) {
                return;
            }

            WorkflowTask current = taskRepository.findById(task.getId())
                    .orElseThrow(() -> new IllegalStateException(
                            "WorkflowTask disappeared after failure update: " + task.getId()));
            // markFailed 在尚有自动重试次数时会进入 RETRY_WAIT；只有真实最终 FAILED
            // 才能登记 FailedTask 或回写原重试结果。
            if (!WorkflowTask.STATUS_FAILED.equals(current.getStatus())) {
                return;
            }

            TaskHandler terminalHandler = handlers.get(current.getType());
            if (terminalHandler != null) terminalHandler.onFinalFailure(current.getPayload());

            int attempts = current.getAttempts() != null ? current.getAttempts() : 0;
            int maxAttempts = current.getMaxAttempts() != null ? current.getMaxAttempts() : 10;
            if (!writeBackRetryResult(current, false, error)) {
                TaskHandler failedHandler = handlers.get(current.getType());
                int manualRetryLimit = failedHandler != null ? failedHandler.manualRetryLimit() : 0;
                failedTaskService.register(
                        current.getTenantId(), current.getCommunityId(),
                        "WORKFLOW_TASK", current.getId(), current.getType(),
                        attempts, maxAttempts, attempts < maxAttempts || manualRetryLimit > 0,
                        "WORKFLOW_TASK_FAILED", error, current.getCorrelationId(),
                        resolveBusinessDomain(current.getType()), manualRetryLimit);
            }
        });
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

    /**
     * 重试结果回写：如果当前 WorkflowTask 是某个 FailedTask 的 retryTaskId，
     * 将结果写回 FailedTask（成功→RECOVERED，失败→FAILED 回退）。
     */
    private boolean writeBackRetryResult(WorkflowTask task, boolean success, String errorMessage) {
        var ref = failedTaskService.findSubmittedByRetryTaskId(task.getId());
        if (ref.isEmpty()) return false;
        if (success) {
            retryResultService.recovered(ref.get().tenantId(), ref.get().communityId(),
                    ref.get().failedTaskId(), task.getId());
        } else {
            retryResultService.failed(ref.get().tenantId(), ref.get().communityId(),
                    ref.get().failedTaskId(), task.getId(),
                    "RETRY_WORKFLOW_TASK_FAILED",
                    errorMessage != null ? errorMessage : "重试任务再次失败");
        }
        return true;
    }
}
