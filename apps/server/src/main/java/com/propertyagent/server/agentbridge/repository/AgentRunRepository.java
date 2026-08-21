package com.propertyagent.server.agentbridge.repository;

import com.propertyagent.server.agentbridge.domain.AgentRun;

import java.util.Optional;
import java.util.UUID;

/**
 * AgentRun Repository 接口（编码约定 §2.2/§2.6）。
 *
 * <p>全部查询用 selectList 封装为 Optional，遵守 P004 selectOne 纪律
 * （确需单条时用 selectList 取首元素，防止 RLS 上下文缺失 0 行崩溃）。</p>
 */
public interface AgentRunRepository {

    /**
     * 插入 AgentRun。
     *
     * @param agentRun AgentRun DO
     */
    void insert(AgentRun agentRun);

    /**
     * 按 ID 更新 AgentRun（乐观锁）。
     *
     * @param agentRun AgentRun DO（必须包含 id 和 version）
     * @return 更新行数
     */
    int updateById(AgentRun agentRun);

    /**
     * 按 agentRunId 查询（全局唯一）。
     *
     * @param tenantId   租户 ID
     * @param agentRunId Agent Run ID
     * @return AgentRun（可空）
     */
    Optional<AgentRun> findByAgentRunId(UUID tenantId, UUID agentRunId);

    /**
     * 按 registrationKey 查询（业务去重）。
     *
     * @param tenantId        租户 ID
     * @param agentType       Agent 类型
     * @param registrationKey 业务去重键
     * @return AgentRun（可空）
     */
    Optional<AgentRun> findByRegistrationKey(UUID tenantId, String agentType, String registrationKey);
}
