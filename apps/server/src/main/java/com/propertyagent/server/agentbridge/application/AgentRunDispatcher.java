package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.customerservice.api.ConversationProcessingStateUpdater;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskRetryResultService;
import com.propertyagent.server.operations.api.FailedTaskService;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Agent Run 调度器（独立 @Scheduled 组件，决策 4）。
 *
 * <p>双阶段设计（假设 3）：
 * (a) 待投递领取：claimForDispatch → markRunning → submitAgentRun；
 * (b) 待轮询回写：claimForPoll → getAgentRun → 终态回写 / 非终态续租。</p>
 *
 * <p>退避 = 租约：瞬时失败续租 lease_until=now+min(300, 2^attempts) 秒；
 * 业务错误 markTerminal(FAILED) 不重试；Runtime 不可用退避保留，
 * 核心人工业务不受影响（PRD 异常降级 10）。</p>
 *
 * <p>每 Run 处理前重建租户上下文（参照 WorkerDispatcher.execute），
 * processing_state 回写与 failed_task 登记在上下文内执行（FORCE RLS 依赖 GUC）。</p>
 */
@Component
public class AgentRunDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AgentRunDispatcher.class);

    private static final int BATCH_SIZE = 10;
    private static final int LEASE_SECONDS = 30;
    private static final int MAX_BACKOFF_SECONDS = 300;
    private static final int MAX_ATTEMPTS_DEFAULT = 10;

    private final AgentRunRepository agentRunRepository;
    private final RuntimeClient runtimeClient;
    private final ConversationProcessingStateUpdater processingStateUpdater;
    private final FailedTaskService failedTaskService;
    private final FailedTaskRetryResultService retryResultService;
    private final TransactionTemplate transactionTemplate;
    private final boolean schedulingEnabled;

    public AgentRunDispatcher(AgentRunRepository agentRunRepository,
                              RuntimeClient runtimeClient,
                              ConversationProcessingStateUpdater processingStateUpdater,
                              FailedTaskService failedTaskService,
                              FailedTaskRetryResultService retryResultService,
                              PlatformTransactionManager transactionManager,
                              @Value("${app.background-dispatchers.scheduling-enabled:true}") boolean schedulingEnabled) {
        this.agentRunRepository = agentRunRepository;
        this.runtimeClient = runtimeClient;
        this.processingStateUpdater = processingStateUpdater;
        this.failedTaskService = failedTaskService;
        this.retryResultService = retryResultService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.schedulingEnabled = schedulingEnabled;
    }

    public void dispatch() {
        Instant now = Instant.now();

        // 阶段 1：待投递领取
        try {
            List<AgentRun> toDispatch = agentRunRepository.claimForDispatch(now, BATCH_SIZE);
            for (AgentRun run : toDispatch) {
                try {
                    processDispatch(run, now);
                } catch (Exception ex) {
                    log.error("dispatch_error agentRunId={} error={}", run.getAgentRunId(), ex.getMessage(), ex);
                }
            }
        } catch (Exception ex) {
            log.error("dispatch_claim_error error={}", ex.getMessage(), ex);
        }

        // 阶段 2：待轮询回写
        try {
            List<AgentRun> toPoll = agentRunRepository.claimForPoll(now, BATCH_SIZE);
            for (AgentRun run : toPoll) {
                try {
                    processPoll(run, now);
                } catch (Exception ex) {
                    log.error("poll_error agentRunId={} error={}", run.getAgentRunId(), ex.getMessage(), ex);
                }
            }
        } catch (Exception ex) {
            log.error("poll_claim_error error={}", ex.getMessage(), ex);
        }
    }

    @Scheduled(fixedDelay = 2000)
    public void scheduledDispatch() { if (schedulingEnabled) dispatch(); }

    private void processDispatch(AgentRun run, Instant now) {
        // 重建租户上下文（WorkerDispatcher 模式，FORCE RLS 依赖 SecurityContextHolder）
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                "worker-agent-run-" + run.getAgentRunId(), null, List.of());
        authentication.setDetails(new TenantContext(run.getTenantId(), run.getCommunityId(), null));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            doProcessDispatch(run, now);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void doProcessDispatch(AgentRun run, Instant now) {
        Instant leaseEnd = now.plusSeconds(LEASE_SECONDS);
        int rows = agentRunRepository.markRunning(run.getId(), now, leaseEnd);
        if (rows == 0) {
            log.debug("dispatch_skip agentRunId={} reason=concurrent_claim", run.getAgentRunId());
            return;
        }
        // markRunning 在数据库中原子递增 attempts；同步内存快照，避免失败登记少计一次。
        run.setAttempts((run.getAttempts() != null ? run.getAttempts() : 0) + 1);

        try {
            RuntimeClient.AgentRunResponse response = runtimeClient.submitAgentRun(run);
            log.info("dispatch_success agentRunId={} runtimeStatus={}", run.getAgentRunId(), response.status());
        } catch (RuntimeUnavailableException ex) {
            // 瞬时失败：退避续租
            int backoff = Math.min(MAX_BACKOFF_SECONDS, (int) Math.pow(2, run.getAttempts()));
            Instant newLeaseEnd = now.plusSeconds(backoff);
            agentRunRepository.extendLease(run.getId(), now, newLeaseEnd);
            log.warn("dispatch_unavailable agentRunId={} attempts={} backoff={}s",
                    run.getAgentRunId(), run.getAttempts(), backoff);
        } catch (RuntimeBusinessException ex) {
            // 业务错误：标记 FAILED 不重试 + 登记 failed_task
            transactionTemplate.executeWithoutResult(status -> {
                agentRunRepository.markTerminal(run.getId(), AgentRun.STATUS_FAILED, ex.getMessage(), now);
                if (!writeBackRetryResult(run, AgentRun.STATUS_FAILED)) {
                    registerFailedTask(run, String.valueOf(ex.getStatusCode()), ex.getMessage());
                }
            });
            log.warn("dispatch_business_error agentRunId={} status={} body={}",
                    run.getAgentRunId(), ex.getStatusCode(), ex.getResponseBody());
        }
    }

    private void processPoll(AgentRun run, Instant now) {
        // 重建租户上下文（WorkerDispatcher 模式）
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                "worker-agent-run-" + run.getAgentRunId(), null, List.of());
        authentication.setDetails(new TenantContext(run.getTenantId(), run.getCommunityId(), null));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            doProcessPoll(run, now);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void doProcessPoll(AgentRun run, Instant now) {
        try {
            RuntimeClient.AgentRunResponse response = runtimeClient.getAgentRun(run.getAgentRunId());
            String runtimeStatus = response.status();

            if (isTerminal(runtimeStatus)) {
                // 终态、失败登记和重试回写必须同事务：回写失败时保留 RUNNING，
                // 让下一轮 poll 重试，不能遗留永久 RETRY_SUBMITTED。
                transactionTemplate.executeWithoutResult(status -> {
                    agentRunRepository.markTerminal(run.getId(), runtimeStatus, null, now);
                    boolean retryResultWritten = writeBackRetryResult(run, runtimeStatus);
                    if (AgentRun.STATUS_FAILED.equals(runtimeStatus) && !retryResultWritten) {
                        registerFailedTask(run, "RUNTIME_FAILED", "Agent Runtime 返回 FAILED");
                    }
                    updateProcessingState(run, runtimeStatus);
                });
                log.info("poll_terminal agentRunId={} runtimeStatus={}", run.getAgentRunId(), runtimeStatus);
            } else {
                // 非终态：续租
                Instant leaseEnd = now.plusSeconds(LEASE_SECONDS);
                agentRunRepository.extendLease(run.getId(), now, leaseEnd);
                log.debug("poll_extend agentRunId={} runtimeStatus={}", run.getAgentRunId(), runtimeStatus);
            }
        } catch (RuntimeUnavailableException ex) {
            // 瞬时失败：续租等待下次轮询
            Instant leaseEnd = now.plusSeconds(LEASE_SECONDS);
            agentRunRepository.extendLease(run.getId(), now, leaseEnd);
            log.warn("poll_unavailable agentRunId={} error={}", run.getAgentRunId(), ex.getMessage());
        } catch (RuntimeBusinessException ex) {
            // 业务错误：标记 FAILED + 登记 failed_task + 回写 processing_state
            transactionTemplate.executeWithoutResult(status -> {
                agentRunRepository.markTerminal(run.getId(), AgentRun.STATUS_FAILED, ex.getMessage(), now);
                if (!writeBackRetryResult(run, AgentRun.STATUS_FAILED)) {
                    registerFailedTask(run, String.valueOf(ex.getStatusCode()), ex.getMessage());
                }
                updateProcessingState(run, AgentRun.STATUS_FAILED);
            });
            log.warn("poll_business_error agentRunId={} status={}", run.getAgentRunId(), ex.getStatusCode());
        }
    }

    /**
     * 登记失败任务（幂等：唯一约束 (tenant_id, task_id) 兜底）。
     */
    private void registerFailedTask(AgentRun run, String errorCode, String errorMessage) {
        int attempts = run.getAttempts() != null ? run.getAttempts() : 0;
        boolean retryable = attempts < MAX_ATTEMPTS_DEFAULT;
        failedTaskService.register(
                run.getTenantId(), run.getCommunityId(), "AGENT_RUN", run.getAgentRunId(),
                "agent_run", attempts, MAX_ATTEMPTS_DEFAULT, retryable,
                errorCode, errorMessage, run.getCorrelationId(),
                resolveBusinessDomain(run.getAgentType()));
    }

    private boolean isTerminal(String status) {
        return AgentRun.STATUS_SUCCEEDED.equals(status)
                || AgentRun.STATUS_WAITING_HUMAN.equals(status)
                || AgentRun.STATUS_FAILED.equals(status)
                || AgentRun.STATUS_CANCELLED.equals(status);
    }

    /**
     * processing_state 回写映射（假设 4）。
     */
    private void updateProcessingState(AgentRun run, String runtimeStatus) {
        String processingState = mapProcessingState(runtimeStatus);
        if (processingState != null) {
            UUID conversationId = getConversationId(run);
            if (conversationId != null) {
                processingStateUpdater.updateProcessingState(
                        run.getTenantId(), conversationId, processingState);
            }
        }
    }

    private String mapProcessingState(String runtimeStatus) {
        return switch (runtimeStatus) {
            case AgentRun.STATUS_SUCCEEDED -> "RESULT";
            case AgentRun.STATUS_WAITING_HUMAN -> "WAITING_HUMAN";
            case AgentRun.STATUS_FAILED -> "FAILED";
            // WAITING_APPROVAL → 保持 PROCESSING（M4 无 L2 工具，M5 接线）
            // CANCELLED → M8 人工取消触发，M4 阶段不出现
            default -> null;
        };
    }

    /**
     * 从 AgentRun 获取 conversationId（payload JSON 中提取）。
     */
    private UUID getConversationId(AgentRun run) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            java.util.Map<String, Object> payload = mapper.readValue(run.getPayload(), java.util.Map.class);
            Object conversationId = payload.get("conversationId");
            if (conversationId instanceof String) {
                return UUID.fromString((String) conversationId);
            }
            return null;
        } catch (Exception ex) {
            log.warn("parse_conversation_id_failed agentRunId={} error={}", run.getAgentRunId(), ex.getMessage());
            return null;
        }
    }

    /**
     * 重试结果回写：如果当前 AgentRun 是某个 FailedTask 的 retryTaskId，
     * 将终态结果写回 FailedTask（SUCCEEDED→RECOVERED，FAILED→FAILED 回退）。
     */
    private boolean writeBackRetryResult(AgentRun run, String runtimeStatus) {
        var ref = failedTaskService.findSubmittedByRetryTaskId(run.getAgentRunId());
        if (ref.isEmpty()) return false;
        if (AgentRun.STATUS_SUCCEEDED.equals(runtimeStatus)
                || AgentRun.STATUS_WAITING_HUMAN.equals(runtimeStatus)) {
            retryResultService.recovered(ref.get().tenantId(), ref.get().communityId(),
                    ref.get().failedTaskId(), run.getAgentRunId());
        } else if (AgentRun.STATUS_FAILED.equals(runtimeStatus)) {
            retryResultService.failed(ref.get().tenantId(), ref.get().communityId(),
                    ref.get().failedTaskId(), run.getAgentRunId(),
                    "RETRY_AGENT_RUN_FAILED", "重试 AgentRun 再次失败");
        } else if (AgentRun.STATUS_CANCELLED.equals(runtimeStatus)) {
            retryResultService.failedNonRetryable(ref.get().tenantId(), ref.get().communityId(),
                    ref.get().failedTaskId(), run.getAgentRunId(),
                    "RETRY_AGENT_RUN_CANCELLED", "重试 AgentRun 已取消");
        }
        return true;
    }

    private static String resolveBusinessDomain(String agentType) {
        if (agentType == null) return AuditEventService.DOMAIN_AGENT;
        return switch (agentType) {
            case AgentRun.TYPE_CUSTOMER_SERVICE -> AuditEventService.DOMAIN_CUSTOMER_SERVICE;
            case AgentRun.TYPE_WORK_ORDER -> AuditEventService.DOMAIN_WORK_ORDER;
            case AgentRun.TYPE_COLLECTION -> AuditEventService.DOMAIN_COLLECTION;
            default -> AuditEventService.DOMAIN_AGENT;
        };
    }
}
