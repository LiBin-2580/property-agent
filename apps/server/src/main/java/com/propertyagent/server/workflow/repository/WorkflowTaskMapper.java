package com.propertyagent.server.workflow.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * workflow_task 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>领取走原生 SQL {@code FOR UPDATE SKIP LOCKED}（System Design §10.1）：
 * 本表不启用 RLS（P003-M2-3 发现 4），Worker 跨租户领取，无需显式租户条件。</p>
 */
@Mapper
public interface WorkflowTaskMapper extends BaseMapper<WorkflowTask> {

    /**
     * 领取一批可执行任务（PENDING 或租约过期的 RUNNING），返回领取到的任务。
     *
     * <p>{@code FOR UPDATE SKIP LOCKED} 保证并发 Worker 不重复领取；
     * 领取即置为 RUNNING 并续租（at-least-once，崩溃后租约过期可重领）。</p>
     *
     * @param now      当前时间
     * @param leaseEnd 新租约截止时间
     * @param limit    单批领取上限
     */
    @Select("""
            SELECT * FROM workflow_task
            WHERE status = 'PENDING'
               OR (status = 'RETRY_WAIT' AND COALESCE(available_at, created_at) <= #{now})
               OR (status = 'RUNNING' AND lease_until IS NOT NULL AND lease_until <= #{now})
            ORDER BY created_at
            LIMIT #{limit}
            FOR UPDATE SKIP LOCKED
            """)
    List<WorkflowTask> claimBatch(@Param("now") Instant now,
                                  @Param("leaseEnd") Instant leaseEnd,
                                  @Param("limit") int limit);

    /**
     * 领取后将任务置为 RUNNING 并写入租约（并发安全：仅当仍为 PENDING 或租约过期时生效）。
     */
    @Update("""
            UPDATE workflow_task
            SET status = 'RUNNING', lease_until = #{leaseEnd}, attempts = attempts + 1, updated_at = #{now}
            WHERE id = #{id}
              AND (status = 'PENDING'
                   OR (status = 'RETRY_WAIT' AND COALESCE(available_at, created_at) <= #{now})
                   OR (status = 'RUNNING' AND lease_until IS NOT NULL AND lease_until <= #{now}))
            """)
    int markRunning(@Param("id") UUID id,
                    @Param("now") Instant now,
                    @Param("leaseEnd") Instant leaseEnd);

    @Update("""
            UPDATE workflow_task
            SET status = CASE WHEN attempts >= max_attempts THEN 'FAILED' ELSE 'RETRY_WAIT' END,
                available_at = CASE WHEN attempts >= max_attempts THEN available_at
                    ELSE CAST(#{now} AS timestamptz) + (LEAST(300, CAST(power(2, attempts) AS int)) * INTERVAL '1 second') END,
                last_error = #{error}, lease_until = NULL, updated_at = #{now},
                completed_at = CASE WHEN attempts >= max_attempts THEN CAST(#{now} AS timestamptz) ELSE NULL END
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int markRetryOrFailed(@Param("id") UUID id, @Param("error") String error,
                          @Param("now") Instant now);
}
