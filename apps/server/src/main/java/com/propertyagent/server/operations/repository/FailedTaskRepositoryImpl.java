package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.operations.domain.FailedTask;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * FailedTask Repository 实现（编码约定 §2.6，selectList 纪律）。
 *
 * <p>注册使用 INSERT ON CONFLICT DO NOTHING（不 check-first）。
 * 版本条件更新防止无版本覆盖。</p>
 */
@Repository
public class FailedTaskRepositoryImpl implements FailedTaskRepository {

    private final FailedTaskMapper failedTaskMapper;

    public FailedTaskRepositoryImpl(FailedTaskMapper failedTaskMapper) {
        this.failedTaskMapper = failedTaskMapper;
    }

    @Override
    public Optional<FailedTask> findById(UUID tenantId, UUID communityId, UUID id) {
        LambdaQueryWrapper<FailedTask> wrapper = new LambdaQueryWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getId, id);
        return failedTaskMapper.selectList(wrapper).stream().findFirst();
    }

    @Override
    public Optional<FailedTask> findBySourceId(UUID tenantId, UUID communityId,
                                                String sourceType, UUID sourceId) {
        LambdaQueryWrapper<FailedTask> wrapper = new LambdaQueryWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getSourceType, sourceType)
                .eq(FailedTask::getSourceId, sourceId);
        return failedTaskMapper.selectList(wrapper).stream().findFirst();
    }

    @Override
    public UUID registerIdempotent(FailedTask failedTask) {
        int inserted = failedTaskMapper.insertIgnore(
                failedTask.getId(),
                failedTask.getTenantId(),
                failedTask.getCommunityId(),
                failedTask.getSourceId(),
                failedTask.getSourceType(),
                failedTask.getTaskType(),
                failedTask.getBusinessDomain(),
                failedTask.getStatus(),
                failedTask.getAttempts() != null ? failedTask.getAttempts() : 0,
                failedTask.getMaxAttempts() != null ? failedTask.getMaxAttempts() : 10,
                failedTask.getManualRetryCount() != null ? failedTask.getManualRetryCount() : 0,
                failedTask.getManualRetryLimit() != null ? failedTask.getManualRetryLimit() : 0,
                failedTask.getLastErrorCode(),
                failedTask.getLastErrorMessage(),
                failedTask.getRetryable() != null && failedTask.getRetryable(),
                failedTask.getCorrelationId(),
                failedTask.getVersion() != null ? failedTask.getVersion() : 0L,
                failedTask.getCreatedAt(),
                failedTask.getUpdatedAt());
        if (inserted == 1) {
            return failedTask.getId();
        }
        // ON CONFLICT DO NOTHING → re-query existing
        return findBySourceId(failedTask.getTenantId(), failedTask.getCommunityId(),
                failedTask.getSourceType(), failedTask.getSourceId())
                .map(FailedTask::getId)
                .orElseThrow(() -> new IllegalStateException(
                        "failed_task registerIdempotent: insert returned 0 but no existing row found"));
    }

    @Override
    public List<FailedTask> list(UUID tenantId, UUID communityId,
                                 String status, Boolean retryable,
                                 Set<String> allowedDomains,
                                 long offset, int limit) {
        LambdaQueryWrapper<FailedTask> wrapper = buildFilter(tenantId, communityId, status, retryable, allowedDomains);
        wrapper.orderByDesc(FailedTask::getUpdatedAt)
                .orderByDesc(FailedTask::getId)
                .last("LIMIT " + limit + " OFFSET " + offset);
        return failedTaskMapper.selectList(wrapper);
    }

    @Override
    public long count(UUID tenantId, UUID communityId,
                      String status, Boolean retryable,
                      Set<String> allowedDomains) {
        LambdaQueryWrapper<FailedTask> wrapper = buildFilter(tenantId, communityId, status, retryable, allowedDomains);
        return failedTaskMapper.selectCount(wrapper);
    }

    @Override
    public int updateStatusWithVersion(UUID tenantId, UUID communityId, UUID id,
                                       long expectedVersion, String newStatus) {
        LambdaUpdateWrapper<FailedTask> wrapper = new LambdaUpdateWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getId, id)
                .eq(FailedTask::getVersion, expectedVersion)
                .set(FailedTask::getStatus, newStatus)
                .set(FailedTask::getVersion, expectedVersion + 1)
                .set(FailedTask::getUpdatedAt, java.time.Instant.now());
        return failedTaskMapper.update(null, wrapper);
    }

    @Override
    public int takeoverWithVersion(UUID tenantId, UUID communityId, UUID id,
                                   long expectedVersion,
                                   UUID takeoverBy, UUID takeoverWorkItemId) {
        LambdaUpdateWrapper<FailedTask> wrapper = new LambdaUpdateWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getId, id)
                .eq(FailedTask::getVersion, expectedVersion)
                .eq(FailedTask::getStatus, "FAILED")
                .set(FailedTask::getStatus, "TAKEN_OVER")
                .set(FailedTask::getTakeoverBy, takeoverBy)
                .set(FailedTask::getTakeoverAt, java.time.Instant.now())
                .set(FailedTask::getTakeoverWorkItemId, takeoverWorkItemId)
                .set(FailedTask::getVersion, expectedVersion + 1)
                .set(FailedTask::getUpdatedAt, java.time.Instant.now());
        return failedTaskMapper.update(null, wrapper);
    }

    @Override
    public int retryWithVersion(UUID tenantId, UUID communityId, UUID id,
                                long expectedVersion, UUID retryTaskId) {
        LambdaUpdateWrapper<FailedTask> wrapper = new LambdaUpdateWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getId, id)
                .eq(FailedTask::getVersion, expectedVersion)
                .in(FailedTask::getStatus, "FAILED", "TAKEN_OVER")
                .eq(FailedTask::getRetryable, true)
                .apply("(manual_retry_limit = 0 OR manual_retry_count < manual_retry_limit)")
                .set(FailedTask::getStatus, "RETRY_SUBMITTED")
                .set(FailedTask::getRetryTaskId, retryTaskId)
                .setSql("manual_retry_count = CASE WHEN manual_retry_limit > 0 THEN manual_retry_count + 1 ELSE manual_retry_count END")
                .set(FailedTask::getVersion, expectedVersion + 1)
                .set(FailedTask::getUpdatedAt, java.time.Instant.now());
        return failedTaskMapper.update(null, wrapper);
    }

    @Override
    public int writeRecovered(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId) {
        LambdaUpdateWrapper<FailedTask> wrapper = new LambdaUpdateWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getId, failedTaskId)
                .eq(FailedTask::getRetryTaskId, retryTaskId)
                .eq(FailedTask::getStatus, "RETRY_SUBMITTED")
                .set(FailedTask::getStatus, "RECOVERED")
                .setSql("version = version + 1")
                .set(FailedTask::getUpdatedAt, java.time.Instant.now());
        return failedTaskMapper.update(null, wrapper);
    }

    @Override
    public int writeFailed(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                           String errorCode, String errorMessage, boolean retryableAfterFailure) {
        LambdaUpdateWrapper<FailedTask> wrapper = new LambdaUpdateWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId)
                .eq(FailedTask::getId, failedTaskId)
                .eq(FailedTask::getRetryTaskId, retryTaskId)
                .eq(FailedTask::getStatus, "RETRY_SUBMITTED")
                .set(FailedTask::getStatus, "FAILED")
                .set(FailedTask::getLastErrorCode, errorCode)
                .set(FailedTask::getLastErrorMessage, errorMessage)
                .setSql("attempts = CASE WHEN manual_retry_limit > 0 THEN attempts ELSE attempts + 1 END")
                .setSql("version = version + 1")
                .set(FailedTask::getUpdatedAt, java.time.Instant.now());
        if (retryableAfterFailure) {
            wrapper.setSql("retryable = CASE WHEN manual_retry_limit > 0 "
                    + "THEN manual_retry_count < manual_retry_limit "
                    + "ELSE CASE WHEN attempts + 1 >= max_attempts THEN false ELSE retryable END END");
        } else {
            wrapper.set(FailedTask::getRetryable, false);
        }
        return failedTaskMapper.update(null, wrapper);
    }

    @Override
    public Optional<FailedTask> findByRetryTaskId(UUID retryTaskId) {
        LambdaQueryWrapper<FailedTask> wrapper = new LambdaQueryWrapper<FailedTask>()
                .eq(FailedTask::getRetryTaskId, retryTaskId)
                .eq(FailedTask::getStatus, "RETRY_SUBMITTED");
        return failedTaskMapper.selectList(wrapper).stream().findFirst();
    }

    private LambdaQueryWrapper<FailedTask> buildFilter(UUID tenantId, UUID communityId,
                                                        String status, Boolean retryable,
                                                        Set<String> allowedDomains) {
        LambdaQueryWrapper<FailedTask> wrapper = new LambdaQueryWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getCommunityId, communityId);
        if (status != null) {
            wrapper.eq(FailedTask::getStatus, status);
        }
        if (retryable != null) {
            wrapper.eq(FailedTask::getRetryable, retryable);
        }
        if (allowedDomains != null && !allowedDomains.isEmpty()) {
            wrapper.in(FailedTask::getBusinessDomain, allowedDomains);
        }
        return wrapper;
    }
}
