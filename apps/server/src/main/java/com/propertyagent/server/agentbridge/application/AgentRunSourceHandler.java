package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskRetryCommand;
import com.propertyagent.server.operations.api.FailedTaskSourceHandler;
import com.propertyagent.server.operations.api.FailedTaskSourceType;
import com.propertyagent.server.operations.api.RetrySubmission;
import com.propertyagent.server.operations.api.SourceSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * AgentRun 失败来源适配器（M8-3c）。
 *
 * <p>实现 {@link FailedTaskSourceHandler}，由 operations 注入并按 sourceType 路由。
 * 提供真实 AgentRun 查询、重试和快照能力。
 * operations 不直查 agent_run 表。</p>
 */
@Component
public class AgentRunSourceHandler implements FailedTaskSourceHandler {

    private static final Logger log = LoggerFactory.getLogger(AgentRunSourceHandler.class);

    private final AgentRunRepository agentRunRepository;
    private final AgentRunRegistrationService registrationService;

    public AgentRunSourceHandler(AgentRunRepository agentRunRepository,
                                  AgentRunRegistrationService registrationService) {
        this.agentRunRepository = agentRunRepository;
        this.registrationService = registrationService;
    }

    @Override
    public FailedTaskSourceType sourceType() {
        return FailedTaskSourceType.AGENT_RUN;
    }

    @Override
    public Optional<SourceSnapshot> findSource(UUID tenantId, UUID communityId, UUID sourceId) {
        return agentRunRepository.findByAgentRunId(tenantId, sourceId)
                .filter(run -> communityId.equals(run.getCommunityId()))
                .map(run -> new SourceSnapshot(
                        run.getAgentRunId(),
                        "agent_run",
                        run.getStatus(),
                        run.getVersion() != null ? run.getVersion() : 0L,
                        AgentRun.STATUS_FAILED.equals(run.getStatus()),
                        trustedBusinessDomain(run.getAgentType()),
                        run.getCorrelationId()
                ));
    }

    /**
     * 从可信 agentType 映射 businessDomain（对齐 AgentToolController.trustedBusinessDomain）。
     */
    private static String trustedBusinessDomain(String agentType) {
        if (agentType == null) return AuditEventService.DOMAIN_AGENT;
        return switch (agentType) {
            case AgentRun.TYPE_CUSTOMER_SERVICE -> AuditEventService.DOMAIN_CUSTOMER_SERVICE;
            case AgentRun.TYPE_WORK_ORDER -> AuditEventService.DOMAIN_WORK_ORDER;
            case AgentRun.TYPE_COLLECTION -> AuditEventService.DOMAIN_COLLECTION;
            default -> AuditEventService.DOMAIN_AGENT;
        };
    }

    @Override
    public RetrySubmission submitRetry(FailedTaskRetryCommand command) {
        // 1. 查找来源 AgentRun
        AgentRun source = agentRunRepository.findByAgentRunId(command.tenantId(), command.sourceId())
                .orElseThrow(() -> new IllegalStateException(
                        "AgentRun not found for retry: " + command.sourceId()));

        // 2. 校验来源仍为 FAILED
        if (!AgentRun.STATUS_FAILED.equals(source.getStatus())) {
            throw new IllegalStateException(
                    "AgentRun is not in FAILED status, cannot retry: status=" + source.getStatus());
        }

        // 3. 创建新的 QUEUED AgentRun（不复活旧 Run）
        String retryRegistrationKey = "failed-task:retry:" + command.failedTaskId()
                + ":v" + command.expectedVersion();
        Map<String, Object> payload = parsePayload(source.getPayload());

        AgentRun newRun = registrationService.registerAgentRun(
                command.tenantId(),
                command.communityId(),
                source.getAgentType(),
                source.getPayloadVersion(),
                payload,
                retryRegistrationKey,
                source.getCorrelationId()
        );

        log.info("agent_run_retry_submitted sourceId={} newAgentRunId={} failedTaskId={}",
                command.sourceId(), newRun.getAgentRunId(), command.failedTaskId());

        return new RetrySubmission(newRun.getAgentRunId());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            return mapper.readValue(payloadJson, Map.class);
        } catch (Exception ex) {
            log.warn("parse_payload_failed error={}", ex.getMessage());
            return Collections.emptyMap();
        }
    }
}
