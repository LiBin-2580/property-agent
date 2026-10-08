package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.FailedTask;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * FailedTask Mapper（MyBatis-Plus，编码约定 §2.6）。
 *
 * <p>insertIgnore 使用 ON CONFLICT DO NOTHING，由 uq_failed_task_source 兜底幂等。</p>
 */
@Mapper
public interface FailedTaskMapper extends BaseMapper<FailedTask> {

    @Insert("INSERT INTO failed_task"
            + "(id, tenant_id, community_id, source_id, source_type, task_type, business_domain,"
            + " status, attempts, max_attempts, manual_retry_count, manual_retry_limit, last_error_code, last_error_message,"
            + " retryable, correlation_id, version, created_at, updated_at)"
            + " VALUES(#{id}, #{tenantId}, #{communityId}, #{sourceId}, #{sourceType}, #{taskType},"
            + " #{businessDomain}, #{status}, #{attempts}, #{maxAttempts}, #{manualRetryCount}, #{manualRetryLimit},"
            + " #{lastErrorCode}, #{lastErrorMessage}, #{retryable}, #{correlationId},"
            + " #{version}, #{createdAt}, #{updatedAt})"
            + " ON CONFLICT (tenant_id, community_id, source_type, source_id) DO NOTHING")
    int insertIgnore(@Param("id") java.util.UUID id,
                     @Param("tenantId") java.util.UUID tenantId,
                     @Param("communityId") java.util.UUID communityId,
                     @Param("sourceId") java.util.UUID sourceId,
                     @Param("sourceType") String sourceType,
                     @Param("taskType") String taskType,
                     @Param("businessDomain") String businessDomain,
                     @Param("status") String status,
                     @Param("attempts") int attempts,
                     @Param("maxAttempts") int maxAttempts,
                     @Param("manualRetryCount") int manualRetryCount,
                     @Param("manualRetryLimit") int manualRetryLimit,
                     @Param("lastErrorCode") String lastErrorCode,
                     @Param("lastErrorMessage") String lastErrorMessage,
                     @Param("retryable") boolean retryable,
                     @Param("correlationId") String correlationId,
                     @Param("version") long version,
                     @Param("createdAt") java.time.Instant createdAt,
                     @Param("updatedAt") java.time.Instant updatedAt);
}
