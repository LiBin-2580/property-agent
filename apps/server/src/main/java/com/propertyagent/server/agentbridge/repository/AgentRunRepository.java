package com.propertyagent.server.agentbridge.repository;

import com.propertyagent.server.agentbridge.domain.AgentRun;

import java.time.Instant;
import java.util.List;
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
     * 按 agentRunId 查询（selectList 纪律，P006-M4-2 AgentRunContextResolver 用）。
     *
     * @param agentRunId Agent Run ID
     * @return AgentRun 列表（0 或 1 条）
     */
    List<AgentRun> selectByAgentRunId(UUID agentRunId);

    /**
     * 按 registrationKey 查询（业务去重）。
     *
     * @param tenantId        租户 ID
     * @param agentType       Agent 类型
     * @param registrationKey 业务去重键
     * @return AgentRun（可空）
     */
    Optional<AgentRun> findByRegistrationKey(UUID tenantId, String agentType, String registrationKey);

    /**
     * 领取一批待投递 Run（QUEUED 或租约过期的 RUNNING）。
     *
     * @param now   当前时间
     * @param limit 单批领取上限
     * @return 领取到的 Run 列表
     */
    List<AgentRun> claimForDispatch(Instant now, int limit);

    /**
     * 领取后将 Run 置为 RUNNING 并写入租约。
     *
     * @param id       Run ID
     * @param now      当前时间
     * @param leaseEnd 新租约截止时间
     * @return 更新行数（0 表示被并发抢走）
     */
    int markRunning(UUID id, Instant now, Instant leaseEnd);

    /**
     * 查询一批待轮询 Run（RUNNING 且租约未过期）。
     *
     * @param now   当前时间
     * @param limit 单批查询上限
     * @return 待轮询 Run 列表
     */
    List<AgentRun> claimForPoll(Instant now, int limit);

    /**
     * 续租（非终态 Run 延长租约）。
     *
     * @param id       Run ID
     * @param now      当前时间
     * @param leaseEnd 新租约截止时间
     * @return 更新行数
     */
    int extendLease(UUID id, Instant now, Instant leaseEnd);

    /**
     * 标记终态（条件更新，终态只写一次，幂等）。
     *
     * @param id        Run ID
     * @param status    终态（SUCCEEDED/WAITING_HUMAN/FAILED/CANCELLED）
     * @param lastError 最后错误信息（可空）
     * @param now       当前时间
     * @return 更新行数（0 表示已为终态）
     */
    int markTerminal(UUID id, String status, String lastError, Instant now);
}
