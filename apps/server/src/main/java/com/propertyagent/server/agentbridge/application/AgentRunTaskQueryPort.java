package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.TaskQueryPort;
import com.propertyagent.server.operations.api.TaskSnapshot;
import com.propertyagent.server.workorder.api.WorkOrderQueryPort;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * AgentRun 任务查询端口实现（M8-4c）。
 *
 * <p>WORK_ORDER 类型通过 WorkOrderQueryPort（workorder.api）查询维修人员和业主信息，
 * 不直查 work_order/property_owner_binding 表。</p>
 */
@Component
public class AgentRunTaskQueryPort implements TaskQueryPort {

    private final AgentRunRepository agentRunRepository;
    private final WorkOrderQueryPort workOrderQueryPort;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AgentRunTaskQueryPort(AgentRunRepository agentRunRepository,
                                  WorkOrderQueryPort workOrderQueryPort) {
        this.agentRunRepository = agentRunRepository;
        this.workOrderQueryPort = workOrderQueryPort;
    }

    @Override
    public String sourceType() {
        return "AGENT_RUN";
    }

    @Override
    public Optional<TaskSnapshot> findById(UUID tenantId, UUID communityId, UUID taskId) {
        return agentRunRepository.findByAgentRunId(tenantId, taskId)
                .filter(run -> run.getTenantId().equals(tenantId))
                .filter(run -> communityId.equals(run.getCommunityId()))
                .map(run -> {
                    UUID assignedRepairerId = null;
                    Set<UUID> ownerAccountIds = Set.of();

                    if (AgentRun.TYPE_WORK_ORDER.equals(run.getAgentType())) {
                        UUID workOrderId = extractWorkOrderId(run.getPayload());
                        if (workOrderId != null) {
                            assignedRepairerId = workOrderQueryPort.findAssignedRepairerId(tenantId, workOrderId)
                                    .orElse(null);
                            ownerAccountIds = workOrderQueryPort.findOwnerAccountIds(tenantId, workOrderId);
                        }
                    }

                    return new TaskSnapshot(
                            run.getAgentRunId(),
                            "AGENT_RUN",
                            run.getAgentType(),
                            run.getStatus(),
                            resolveBusinessDomain(run.getAgentType()),
                            assignedRepairerId,
                            ownerAccountIds,
                            run.getAttempts() != null ? run.getAttempts() : 0,
                            sanitizeError(run.getLastError()),
                            null,
                            run.getCorrelationId(),
                            run.getVersion() != null ? run.getVersion() : null,
                            run.getCreatedAt(),
                            isTerminal(run.getStatus()) ? run.getUpdatedAt() : null
                    );
                });
    }

    @SuppressWarnings("unchecked")
    private UUID extractWorkOrderId(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) return null;
        try {
            Map<String, Object> payload = objectMapper.readValue(payloadJson, Map.class);
            Object woId = payload.get("workOrderId");
            if (woId instanceof String s) return UUID.fromString(s);
            return null;
        } catch (Exception e) {
            return null;
        }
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

    private static String sanitizeError(String error) {
        if (error == null) return null;
        return error.length() > 500 ? error.substring(0, 500) + "..." : error;
    }

    private static boolean isTerminal(String status) {
        return AgentRun.STATUS_SUCCEEDED.equals(status)
                || AgentRun.STATUS_FAILED.equals(status)
                || AgentRun.STATUS_CANCELLED.equals(status);
    }
}
