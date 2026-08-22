package com.propertyagent.server.agentbridge.api;

import com.propertyagent.server.agentbridge.domain.AgentRun;

import java.util.Map;
import java.util.UUID;

/**
 * Agent Run 登记服务接口（幂等，NFR-REL-001）。
 *
 * <p>同 registrationKey 重复登记返回已存在 Run；
 * 并发重复登记由数据库唯一约束兜底（DuplicateKeyException 捕获后重查返回已存在行）。</p>
 */
public interface AgentRunRegistrationService {

    /**
     * 登记 Agent Run（幂等）。
     *
     * @param tenantId        租户 ID
     * @param communityId     小区 ID
     * @param agentType       Agent 类型（CUSTOMER_SERVICE/WORK_ORDER/COLLECTION/ORCHESTRATOR）
     * @param payloadVersion  载荷版本（如 "agent-run-v1"）
     * @param payload         载荷内容（conversationId/messageId 等）
     * @param registrationKey 业务去重键（如 conversation:{id}:message:{id}）
     * @param correlationId   关联 ID（可空）
     * @return 已存在或新建的 AgentRun
     */
    AgentRun registerAgentRun(UUID tenantId, UUID communityId, String agentType,
                              String payloadVersion, Map<String, Object> payload,
                              String registrationKey, String correlationId);
}
