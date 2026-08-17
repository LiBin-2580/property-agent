package com.propertyagent.server.importjob.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.importjob.domain.IdempotencyRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.UUID;

/**
 * idempotency_record 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>复合主键 (tenant_id, key)，RLS 仅按 tenant_id 过滤（V7 §5.4）。</p>
 */
@Mapper
public interface IdempotencyMapper extends BaseMapper<IdempotencyRecord> {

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