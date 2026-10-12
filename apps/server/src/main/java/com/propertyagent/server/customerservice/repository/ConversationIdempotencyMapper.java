package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.customerservice.domain.IdempotencyRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.UUID;

/**
 * idempotency_record 数据访问（共享表，M2-3 建；RLS 仅按 tenant_id 过滤，V7 §5.4）。
 *
 * <p>customerservice 独立访问同一张表（Modulith 边界，P004-M3-2 spec 假设 4）；
 * 仅提供幂等三态所需的最小访问面（selectList/insert 由 BaseMapper 提供）。</p>
 */
@Mapper
public interface ConversationIdempotencyMapper extends BaseMapper<IdempotencyRecord> {

    /** 23.c 独立 namespace 的原子首次 claim/过期 reclaim。 */
    @Insert("INSERT INTO idempotency_record AS existing_record "
            + "(tenant_id, key, request_hash, response, status, created_at, expires_at) "
            + "VALUES (#{tenantId}, #{key}, #{requestHash}, NULL, 'RUNNING', statement_timestamp(), "
            + "statement_timestamp() + INTERVAL '24 hours') ON CONFLICT (tenant_id, key) DO UPDATE SET "
            + "request_hash = EXCLUDED.request_hash, response = NULL, status = 'RUNNING', "
            + "created_at = statement_timestamp(), expires_at = statement_timestamp() + INTERVAL '24 hours' "
            + "WHERE existing_record.expires_at <= statement_timestamp()")
    int claimOrReclaimConversationWorkOrder(@Param("tenantId") UUID tenantId,
                                           @Param("key") String key,
                                           @Param("requestHash") String requestHash);

    /** 锁住 23.c 物理键对应记录，锁后使用数据库时钟复核到期边界。 */
    @Select("SELECT tenant_id AS tenantId, key, request_hash AS requestHash, response::text AS response, "
            + "status, created_at AS createdAt, expires_at AS expiresAt FROM idempotency_record "
            + "WHERE tenant_id = #{tenantId} AND key = #{key} FOR UPDATE")
    @Results({
        @Result(property = "tenantId", column = "tenantId"), @Result(property = "key", column = "key"),
        @Result(property = "requestHash", column = "requestHash"), @Result(property = "response", column = "response"),
        @Result(property = "status", column = "status"), @Result(property = "createdAt", column = "createdAt"),
        @Result(property = "expiresAt", column = "expiresAt")
    })
    IdempotencyRecord lockConversationWorkOrderClaim(@Param("tenantId") UUID tenantId,
                                                     @Param("key") String key);

    /** 仅在精确 23.c 物理键、未过期条件下完成成功快照。 */
    @Update("UPDATE idempotency_record SET response = #{envelope, jdbcType=OTHER, "
            + "typeHandler=com.propertyagent.server.shared.JsonbStringTypeHandler}, status = 'COMPLETED' "
            + "WHERE tenant_id = #{tenantId} AND key = #{key} AND request_hash = #{requestHash} "
            + "AND status = 'RUNNING' AND expires_at > statement_timestamp()")
    int completeConversationWorkOrderClaim(@Param("tenantId") UUID tenantId,
                                           @Param("key") String key,
                                           @Param("requestHash") String requestHash,
                                           @Param("envelope") String envelope);

    @Select("SELECT statement_timestamp()")
    Instant selectConversationWorkOrderDatabaseTime();

    /** 23.c 独立清理：只识别 99 字符 Key 和本操作的合格成功 envelope。 */
    @Select("SELECT MIN(expires_at) FROM idempotency_record WHERE tenant_id = #{tenantId} "
            + "AND status='COMPLETED' AND expires_at<=statement_timestamp() "
            + "AND char_length(key)=99 AND key ~ '^createWorkOrderFromConversation:v1:[0-9a-f]{64}$' "
            + "AND jsonb_typeof(response)='object' AND response->>'schemaVersion'='1' "
            + "AND response->>'operationId'='createWorkOrderFromConversation' "
            + "AND response->>'tenantId'=#{tenantId}::text AND response->>'communityId'=#{communityId}::text")
    Instant selectOldestExpiredConversationWorkOrderSnapshot(@Param("tenantId") UUID tenantId,
                                                              @Param("communityId") UUID communityId);

    @Select("SELECT COUNT(*) FROM idempotency_record WHERE tenant_id = #{tenantId} "
            + "AND status='COMPLETED' AND expires_at<=statement_timestamp() "
            + "AND char_length(key)=99 AND key ~ '^createWorkOrderFromConversation:v1:[0-9a-f]{64}$' "
            + "AND (jsonb_typeof(response) IS DISTINCT FROM 'object' "
            + "OR response->>'schemaVersion' IS DISTINCT FROM '1' "
            + "OR response->>'operationId' IS DISTINCT FROM 'createWorkOrderFromConversation' "
            + "OR response->>'tenantId' IS DISTINCT FROM #{tenantId}::text "
            + "OR response->>'communityId' IS DISTINCT FROM #{communityId}::text "
            + "OR response->>'actorId' IS NULL OR response->>'conversationId' IS NULL "
            + "OR response->>'sourceMessageId' IS NULL OR response->>'workOrderId' IS NULL)")
    long countMalformedExpiredConversationWorkOrderSnapshots(@Param("tenantId") UUID tenantId,
                                                               @Param("communityId") UUID communityId);

    /** 清除 23.c 合格过期快照，并用候选版本字段防止误删并发 reclaim 的新行。 */
    @Select("WITH candidates AS (SELECT tenant_id,key,created_at,request_hash,expires_at "
            + "FROM idempotency_record WHERE tenant_id=#{tenantId} AND status='COMPLETED' "
            + "AND expires_at<=statement_timestamp() AND char_length(key)=99 "
            + "AND key ~ '^createWorkOrderFromConversation:v1:[0-9a-f]{64}$' "
            + "AND jsonb_typeof(response)='object' AND response->>'schemaVersion'='1' "
            + "AND response->>'operationId'='createWorkOrderFromConversation' "
            + "AND response->>'tenantId'=#{tenantId}::text AND response->>'communityId'=#{communityId}::text "
            + "AND response->>'actorId' IS NOT NULL AND response->>'conversationId' IS NOT NULL "
            + "AND response->>'sourceMessageId' IS NOT NULL AND response->>'workOrderId' IS NOT NULL "
            + "ORDER BY expires_at,key LIMIT #{batchSize} FOR UPDATE SKIP LOCKED), "
            + "deleted AS (DELETE FROM idempotency_record target USING candidates candidate "
            + "WHERE target.tenant_id=candidate.tenant_id AND target.key=candidate.key "
            + "AND target.created_at=candidate.created_at AND target.request_hash=candidate.request_hash "
            + "AND target.expires_at=candidate.expires_at AND target.status='COMPLETED' "
            + "AND target.expires_at<=statement_timestamp() AND char_length(target.key)=99 "
            + "AND target.key ~ '^createWorkOrderFromConversation:v1:[0-9a-f]{64}$' "
            + "AND target.response->>'operationId'='createWorkOrderFromConversation' "
            + "AND target.response->>'tenantId'=#{tenantId}::text "
            + "AND target.response->>'communityId'=#{communityId}::text RETURNING target.key) "
            + "SELECT COUNT(*) FROM deleted")
    int deleteExpiredConversationWorkOrderSnapshots(@Param("tenantId") UUID tenantId,
                                                     @Param("communityId") UUID communityId,
                                                     @Param("batchSize") int batchSize);

    /** 首次 claim 或原子回收已过期行；未过期冲突不修改，由调用方锁定并检查记录。 */
    @Insert("INSERT INTO idempotency_record AS existing_record "
            + "(tenant_id, key, request_hash, response, status, created_at, expires_at) "
            + "VALUES (#{tenantId}, #{key}, #{requestHash}, NULL, 'RUNNING', statement_timestamp(), "
            + "statement_timestamp() + INTERVAL '24 hours') ON CONFLICT (tenant_id, key) DO UPDATE SET "
            + "request_hash = EXCLUDED.request_hash, response = NULL, status = 'RUNNING', "
            + "created_at = statement_timestamp(), expires_at = statement_timestamp() + INTERVAL '24 hours' "
            + "WHERE existing_record.expires_at <= statement_timestamp()")
    int claimOrReclaimStaffConversation(@Param("tenantId") UUID tenantId,
                                       @Param("key") String key,
                                       @Param("requestHash") String requestHash);

    /** 锁住冲突记录；锁等待结束后调用方再读一次数据库时间判断 24 小时边界。 */
    @Select("SELECT tenant_id AS tenantId, key, request_hash AS requestHash, response::text AS response, "
            + "status, created_at AS createdAt, expires_at AS expiresAt FROM idempotency_record "
            + "WHERE tenant_id = #{tenantId} AND key = #{key} FOR UPDATE")
    @Results({
        @Result(property = "tenantId", column = "tenantId"),
        @Result(property = "key", column = "key"),
        @Result(property = "requestHash", column = "requestHash"),
        @Result(property = "response", column = "response"),
        @Result(property = "status", column = "status"),
        @Result(property = "createdAt", column = "createdAt"),
        @Result(property = "expiresAt", column = "expiresAt")
    })
    IdempotencyRecord lockStaffConversationClaim(@Param("tenantId") UUID tenantId,
                                                 @Param("key") String key);

    /** 条件回收过期的本命名空间记录，时间取更新语句执行时的数据库时钟。 */
    @Update("UPDATE idempotency_record SET request_hash = #{requestHash}, response = NULL, status = 'RUNNING', "
            + "created_at = statement_timestamp(), expires_at = statement_timestamp() + INTERVAL '24 hours' "
            + "WHERE tenant_id = #{tenantId} AND key = #{key} AND status IN ('RUNNING', 'COMPLETED') "
            + "AND expires_at <= statement_timestamp()")
    int reclaimStaffConversationClaim(@Param("tenantId") UUID tenantId,
                                      @Param("key") String key,
                                      @Param("requestHash") String requestHash);

    /** 完成时校验本次指纹与 24 小时窗口，快照 envelope 与业务写入同事务。 */
    @Update("UPDATE idempotency_record SET response = #{envelope, jdbcType=OTHER, "
            + "typeHandler=com.propertyagent.server.shared.JsonbStringTypeHandler}, status = 'COMPLETED' "
            + "WHERE tenant_id = #{tenantId} AND key = #{key} AND request_hash = #{requestHash} "
            + "AND status = 'RUNNING' AND expires_at > statement_timestamp()")
    int completeStaffConversationClaim(@Param("tenantId") UUID tenantId,
                                       @Param("key") String key,
                                       @Param("requestHash") String requestHash,
                                       @Param("envelope") String envelope);

    @Select("SELECT statement_timestamp()")
    Instant selectDatabaseStatementTime();

    /** 当前双域下 23.b Key 命名空间中最早过期时刻，用于监控物理清理目标。 */
    @Select("SELECT MIN(expires_at) FROM idempotency_record WHERE tenant_id = #{tenantId} "
            + "AND status = 'COMPLETED' AND expires_at <= statement_timestamp() "
            + "AND char_length(key) = 91 AND key ~ '^createStaffConversation:v1:[0-9a-f]{64}$' "
            + "AND response->>'communityId' = #{communityId}::text")
    Instant selectOldestExpiredStaffConversationSnapshot(@Param("tenantId") UUID tenantId,
                                                         @Param("communityId") UUID communityId);

    /** 不满足 envelope 的过期快照只告警、不删除。 */
    @Select("SELECT COUNT(*) FROM idempotency_record WHERE tenant_id = #{tenantId} "
            + "AND status = 'COMPLETED' AND expires_at <= statement_timestamp() "
            + "AND char_length(key) = 91 AND key ~ '^createStaffConversation:v1:[0-9a-f]{64}$' "
            + "AND (response->>'communityId' IS NULL OR response->>'communityId' = #{communityId}::text) "
            + "AND (jsonb_typeof(response) IS DISTINCT FROM 'object' "
            + "OR response->>'schemaVersion' IS DISTINCT FROM '1' "
            + "OR response->>'operationId' IS DISTINCT FROM 'createStaffConversation' "
            + "OR response->>'actorId' IS NULL OR response->>'conversationId' IS NULL)")
    long countMalformedExpiredStaffConversationSnapshots(@Param("tenantId") UUID tenantId,
                                                          @Param("communityId") UUID communityId);

    /** customerservice 专属物理清理；只删合格 envelope 且仍与锁定候选版本完全相同的行。 */
    @Select("WITH candidates AS ("
            + "SELECT tenant_id, key, created_at, request_hash, expires_at FROM idempotency_record "
            + "WHERE tenant_id = #{tenantId} AND status = 'COMPLETED' "
            + "AND expires_at <= statement_timestamp() AND char_length(key) = 91 "
            + "AND key ~ '^createStaffConversation:v1:[0-9a-f]{64}$' "
            + "AND jsonb_typeof(response) = 'object' AND response->>'schemaVersion' = '1' "
            + "AND response->>'operationId' = 'createStaffConversation' "
            + "AND response->>'communityId' = #{communityId}::text "
            + "AND response->>'actorId' IS NOT NULL AND response->>'conversationId' IS NOT NULL "
            + "ORDER BY expires_at, key LIMIT #{batchSize} FOR UPDATE SKIP LOCKED), "
            + "deleted AS (DELETE FROM idempotency_record target USING candidates candidate "
            + "WHERE target.tenant_id = candidate.tenant_id AND target.key = candidate.key "
            + "AND target.created_at = candidate.created_at AND target.request_hash = candidate.request_hash "
            + "AND target.expires_at = candidate.expires_at AND target.status = 'COMPLETED' "
            + "AND target.expires_at <= statement_timestamp() AND char_length(target.key) = 91 "
            + "AND target.key ~ '^createStaffConversation:v1:[0-9a-f]{64}$' "
            + "AND target.response->>'schemaVersion' = '1' "
            + "AND target.response->>'operationId' = 'createStaffConversation' "
            + "AND target.response->>'communityId' = #{communityId}::text "
            + "RETURNING target.key) SELECT COUNT(*) FROM deleted")
    int deleteExpiredStaffConversationSnapshots(@Param("tenantId") UUID tenantId,
                                               @Param("communityId") UUID communityId,
                                               @Param("batchSize") int batchSize);

    /**
     * 完成：写入响应快照并置 COMPLETED（仅当仍为 RUNNING）。
     * response 为 jsonb 列，需显式 typeHandler（P003-M2-3 发现 10）。
     */
    @Update("UPDATE idempotency_record SET response = #{response, jdbcType=OTHER, "
            + "typeHandler=com.propertyagent.server.shared.JsonbStringTypeHandler}, "
            + "status = 'COMPLETED' "
            + "WHERE tenant_id = #{tenantId} AND key = #{key} AND status = 'RUNNING'")
    int complete(@Param("tenantId") UUID tenantId, @Param("key") String key,
                 @Param("response") String responseJson);
}
