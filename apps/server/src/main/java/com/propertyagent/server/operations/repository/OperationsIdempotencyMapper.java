package com.propertyagent.server.operations.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * Operations 幂等记录 Mapper（复用共享表 idempotency_record，V7 主键 (tenant_id, key)）。
 *
 * <p>SQL 与 AgentIdempotencyMapper 一致，但归属 operations 模块，
 * 遵守 Spring Modulith 模块边界（operations 不得依赖 agentbridge.repository）。</p>
 */
@Mapper
public interface OperationsIdempotencyMapper {

    @Select("SELECT tenant_id, key, request_hash, status, response, created_at, expires_at " +
            "FROM idempotency_record WHERE tenant_id = #{tenantId}::uuid AND key = #{key}")
    List<Map<String, Object>> findListByKey(@Param("tenantId") String tenantId,
                                            @Param("key") String key);

    /**
     * 原子 claim：INSERT 或过期记录重新 claim。
     *
     * @return 1=claim 成功（新插入或过期重新 claim），0=未过期记录已存在
     */
    @Insert("INSERT INTO idempotency_record (tenant_id, key, request_hash, status, created_at, expires_at) " +
            "VALUES (#{tenantId}::uuid, #{key}, #{requestHash}, 'RUNNING', NOW(), NOW() + INTERVAL '24 hours') " +
            "ON CONFLICT (tenant_id, key) DO UPDATE " +
            "SET request_hash = EXCLUDED.request_hash, status = 'RUNNING', response = NULL, " +
            "    created_at = NOW(), expires_at = NOW() + INTERVAL '24 hours' " +
            "WHERE idempotency_record.expires_at < NOW()")
    int atomicClaim(@Param("tenantId") String tenantId,
                    @Param("key") String key,
                    @Param("requestHash") String requestHash);

    /**
     * 标记完成：限定 tenant_id + key + request_hash + status='RUNNING'。
     *
     * @return 受影响行数（0=并发完成或记录不存在，必须检查）
     */
    @Update("UPDATE idempotency_record SET status = 'COMPLETED', response = #{response}::jsonb " +
            "WHERE tenant_id = #{tenantId}::uuid AND key = #{key} " +
            "AND request_hash = #{requestHash} AND status = 'RUNNING'")
    int complete(@Param("tenantId") String tenantId,
                 @Param("key") String key,
                 @Param("requestHash") String requestHash,
                 @Param("response") String response);

    /**
     * 删除仍为 RUNNING 且 request_hash 匹配的记录。
     *
     * @return 删除行数
     */
    @Update("DELETE FROM idempotency_record " +
            "WHERE tenant_id = #{tenantId}::uuid AND key = #{key} " +
            "AND request_hash = #{requestHash} AND status = 'RUNNING'")
    int deleteRunningIfMatch(@Param("tenantId") String tenantId,
                             @Param("key") String key,
                             @Param("requestHash") String requestHash);
}
