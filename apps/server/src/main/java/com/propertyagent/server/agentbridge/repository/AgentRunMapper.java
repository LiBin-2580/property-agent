package com.propertyagent.server.agentbridge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * agent_run 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>Dispatcher 领取走原生 SQL {@code FOR UPDATE SKIP LOCKED}（System Design §10.1）：
 * 本表不启用 RLS（V12_1 移除，参照 workflow_task 先例），Worker 跨租户领取，
 * 应用层显式 tenant 过滤（coding-conventions §2.6 双保险）。</p>
 */
@Mapper
public interface AgentRunMapper extends BaseMapper<AgentRun> {

    /**
     * 领取一批待投递 Run（QUEUED 或租约过期的 RUNNING）。
     *
     * <p>{@code FOR UPDATE SKIP LOCKED} 保证并发 Dispatcher 不重复领取。</p>
     *
     * @param now   当前时间
     * @param limit 单批领取上限
     * @return 领取到的 Run 列表
     */
    @Select("""
            SELECT * FROM agent_run
            WHERE status = 'QUEUED'
               OR (status = 'RUNNING' AND lease_until < #{now})
            ORDER BY created_at
            LIMIT #{limit}
            FOR UPDATE SKIP LOCKED
            """)
    List<AgentRun> claimForDispatch(@Param("now") Instant now,
                                    @Param("limit") int limit);

    /**
     * 领取后将 Run 置为 RUNNING 并写入租约（并发安全：仅当仍为 QUEUED 或租约过期时生效）。
     *
     * @param id       Run ID
     * @param now      当前时间
     * @param leaseEnd 新租约截止时间
     * @return 更新行数（0 表示被并发抢走）
     */
    @Update("""
            UPDATE agent_run
            SET status = 'RUNNING', lease_until = #{leaseEnd}, attempts = attempts + 1, updated_at = #{now}
            WHERE id = #{id}
              AND (status = 'QUEUED' OR (status = 'RUNNING' AND lease_until < #{now}))
            """)
    int markRunning(@Param("id") UUID id,
                    @Param("now") Instant now,
                    @Param("leaseEnd") Instant leaseEnd);

    /**
     * 查询一批待轮询 Run（RUNNING 且租约未过期）。
     *
     * <p>只读查询，无需 SKIP LOCKED——getAgentRun 只读，多实例重复轮询无害。</p>
     *
     * @param now   当前时间
     * @param limit 单批查询上限
     * @return 待轮询 Run 列表
     */
    @Select("""
            SELECT * FROM agent_run
            WHERE status = 'RUNNING' AND lease_until >= #{now}
            ORDER BY updated_at
            LIMIT #{limit}
            """)
    List<AgentRun> claimForPoll(@Param("now") Instant now,
                                @Param("limit") int limit);

    /**
     * 续租（非终态 Run 延长租约）。
     *
     * @param id       Run ID
     * @param now      当前时间
     * @param leaseEnd 新租约截止时间
     * @return 更新行数
     */
    @Update("""
            UPDATE agent_run
            SET lease_until = #{leaseEnd}, updated_at = #{now}
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int extendLease(@Param("id") UUID id,
                    @Param("now") Instant now,
                    @Param("leaseEnd") Instant leaseEnd);

    /**
     * 标记终态（条件更新，终态只写一次，幂等）。
     *
     * @param id        Run ID
     * @param status    终态（SUCCEEDED/WAITING_HUMAN/FAILED/CANCELLED）
     * @param lastError 最后错误信息（可空）
     * @param now       当前时间
     * @return 更新行数（0 表示已为终态）
     */
    @Update("""
            UPDATE agent_run
            SET status = #{status}, last_error = #{lastError}, updated_at = #{now}
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int markTerminal(@Param("id") UUID id,
                     @Param("status") String status,
                     @Param("lastError") String lastError,
                     @Param("now") Instant now);
}
