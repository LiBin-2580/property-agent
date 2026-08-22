package com.propertyagent.server.agentbridge.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Map;
import java.util.Optional;

/**
 * 幂等记录 Mapper（复用共享表 idempotency_record，显式 bean 名 `agentbridgeIdempotencyMapper`）。
 *
 * <p>三态语义（System Design §9.1）：RUNNING/COMPLETED/FAILED。</p>
 */
@Mapper
public interface AgentIdempotencyMapper {

    /**
     * 按幂等键查询记录。
     */
    @Select("SELECT id, idempotency_key, operation, request_hash, status, response, created_at " +
            "FROM idempotency_record WHERE idempotency_key = #{key}")
    Optional<Map<String, Object>> findByKey(@Param("key") String key);

    /**
     * 尝试插入 RUNNING 状态记录（幂等键唯一约束兜底）。
     *
     * @return 插入成功返回 true，唯一约束冲突返回 false
     */
    @Insert("INSERT INTO idempotency_record (id, idempotency_key, operation, request_hash, status, created_at) " +
            "VALUES (gen_random_uuid(), #{key}, #{operation}, #{requestHash}, 'RUNNING', NOW()) " +
            "ON CONFLICT (idempotency_key) DO NOTHING")
    int tryInsertRunning(@Param("key") String key, @Param("operation") String operation,
                         @Param("requestHash") String requestHash);

    /**
     * 标记完成。
     */
    @Update("UPDATE idempotency_record SET status = 'COMPLETED', response = #{response} " +
            "WHERE idempotency_key = #{key} AND status = 'RUNNING'")
    int complete(@Param("key") String key, @Param("response") String response);

    /**
     * 删除幂等记录（失败时允许重试）。
     */
    @Update("DELETE FROM idempotency_record WHERE idempotency_key = #{key}")
    int deleteByIdempotencyKey(@Param("key") String key);
}
