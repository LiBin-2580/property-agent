package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

/**
 * Agent Run 登记服务实现（幂等，NFR-REL-001）。
 *
 * <p>先按 registrationKey 查重：存在直接返回（幂等）；
 * 不存在则构造 QUEUED AgentRun 并 insert；
 * 唯一约束冲突（并发重复登记）捕获后重查返回已存在行。</p>
 */
@Service
public class AgentRunRegistrationServiceImpl implements AgentRunRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(AgentRunRegistrationServiceImpl.class);

    private final AgentRunRepository agentRunRepository;
    private final ObjectMapper objectMapper;

    public AgentRunRegistrationServiceImpl(AgentRunRepository agentRunRepository, ObjectMapper objectMapper) {
        this.agentRunRepository = agentRunRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public AgentRun registerAgentRun(UUID tenantId, UUID communityId, String agentType,
                                     String payloadVersion, Map<String, Object> payload,
                                     String registrationKey, String correlationId) {
        // 1. 按 registrationKey 查重（幂等）
        var existing = agentRunRepository.findByRegistrationKey(tenantId, agentType, registrationKey);
        if (existing.isPresent()) {
            log.info("agent_run_registration agentRunId={} tenantId={} agentType={} registrationKey={} result=REUSED",
                    existing.get().getAgentRunId(), tenantId, agentType, registrationKey);
            return existing.get();
        }

        // 2. 构造新 AgentRun
        AgentRun agentRun = new AgentRun();
        agentRun.setId(UUID.randomUUID());
        agentRun.setTenantId(tenantId);
        agentRun.setCommunityId(communityId);
        agentRun.setAgentRunId(UUID.randomUUID());
        agentRun.setAgentType(agentType);
        agentRun.setStatus(AgentRun.STATUS_QUEUED);
        agentRun.setPayloadVersion(payloadVersion);
        agentRun.setRegistrationKey(registrationKey);
        agentRun.setCorrelationId(correlationId);
        agentRun.setAttempts(0);
        agentRun.setVersion(0L);

        // 3. JSON 序列化 payload
        try {
            agentRun.setPayload(objectMapper.writeValueAsString(payload));
        } catch (JacksonException e) {
            log.error("agent_run_registration_json_error tenantId={} agentType={} registrationKey={} error={}",
                    tenantId, agentType, registrationKey, e.getMessage());
            throw new RuntimeException("Failed to serialize agent run payload", e);
        }

        // 4. 插入（唯一约束冲突 → 重查返回已存在行）
        try {
            agentRunRepository.insert(agentRun);
            log.info("agent_run_registration agentRunId={} tenantId={} agentType={} registrationKey={} result=CREATED",
                    agentRun.getAgentRunId(), tenantId, agentType, registrationKey);
            return agentRun;
        } catch (DuplicateKeyException e) {
            log.warn("agent_run_registration_duplicate tenantId={} agentType={} registrationKey={}",
                    tenantId, agentType, registrationKey);
            return agentRunRepository.findByRegistrationKey(tenantId, agentType, registrationKey)
                    .orElseThrow(() -> new RuntimeException("AgentRun not found after DuplicateKeyException", e));
        }
    }
}
