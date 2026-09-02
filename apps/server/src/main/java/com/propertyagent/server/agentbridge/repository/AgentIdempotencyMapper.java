package com.propertyagent.server.agentbridge.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Agent 工具幂等记录 Mapper（复用共享表 idempotency_record）。
 *
 * <p>表结构对齐 V7 Migration：主键 (tenant_id, key)，无 operation 列。
 * Agent 工具使用 `agent-tool:SHA-256(agentRunId|toolName|payload)` 命名空间
 * 隔离业务键（P006-M4-4b 方案 A′）。</p>
 *
 * <p>三态语义（System Design §9.1）：RUNNING/COMPLETED。</p>
 */
@Mapper
public interface AgentIdempotencyMapper {

    /**
     * 按租户 + 幂等键查询记录。
     */
    @Select("SELECT tenant_id, key, request_hash, status, response, created_at, expires_at " +
            "FROM idempotency_record WHERE tenant_id = #{tenantId}::uuid AND key = #{key}")
    Optional<Map<String, Object>> findByKey(@Param("tenantId") String tenantId,
                                            @Param("key") String key);

    /**
     * 按租户 + 幂等键查询记录（返回 List，避免 MyBatis Optional 映射问题）。
     */
    @Select("SELECT tenant_id, key, request_hash, status, response, created_at, expires_at " +
            "FROM idempotency_record WHERE tenant_id = #{tenantId}::uuid AND key = #{key}")
    List<Map<String, Object>> findListByKey(@Param("tenantId") String tenantId,
                                            @Param("key") String key);

    /**
     * 尝试插入 RUNNING 状态记录（主键 (tenant_id, key) 唯一约束兜底）。
     *
     * @return 插入成功返回 1，唯一约束冲突返回 0
     */
    @Insert("INSERT INTO idempotency_record (tenant_id, key, request_hash, status, created_at, expires_at) " +
            "VALUES (#{tenantId}::uuid, #{key}, #{requestHash}, 'RUNNING', NOW(), NOW() + INTERVAL '24 hours') " +
            "ON CONFLICT (tenant_id, key) DO NOTHING")
    int tryInsertRunning(@Param("tenantId") String tenantId,
                         @Param("key") String key,
                         @Param("requestHash") String requestHash);

    /**
     * 标记完成：写入响应快照并置 COMPLETED。
     */
    @Update("UPDATE idempotency_record SET status = 'COMPLETED', response = #{response}::jsonb " +
            "WHERE tenant_id = #{tenantId}::uuid AND key = #{key} AND status = 'RUNNING'")
    int complete(@Param("tenantId") String tenantId,
                 @Param("key") String key,
                 @Param("response") String response);

    /**
     * 删除过期记录（惰性清理）。
     */
    @Update("DELETE FROM idempotency_record WHERE expires_at < NOW()")
    int deleteExpired();
}
