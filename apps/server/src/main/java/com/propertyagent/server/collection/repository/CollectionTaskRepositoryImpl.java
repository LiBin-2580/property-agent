package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.collection.domain.CollectionTask;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 催缴任务仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律 selectList（P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor）；
 * 租户条件显式携带（RLS 之外的双保险）。</p>
 */
@Repository
public class CollectionTaskRepositoryImpl implements CollectionTaskRepository {

    private final CollectionTaskMapper mapper;

    public CollectionTaskRepositoryImpl(CollectionTaskMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<CollectionTask> findById(UUID tenantId, UUID taskId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionTask>()
                        .eq(CollectionTask::getTenantId, tenantId)
                        .eq(CollectionTask::getId, taskId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<CollectionTask> lockByIdInCommunity(UUID tenantId, UUID communityId, UUID taskId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionTask>()
                        .eq(CollectionTask::getTenantId, tenantId)
                        .eq(CollectionTask::getCommunityId, communityId)
                        .eq(CollectionTask::getId, taskId)
                        .last("FOR UPDATE"))
                .stream().findFirst();
    }

    @Override
    public List<CollectionTask> findByStatus(UUID tenantId, String status, long offset, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getStatus, status)
                .orderByDesc(CollectionTask::getCreatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countByStatus(UUID tenantId, String status) {
        return mapper.selectCount(new LambdaQueryWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getStatus, status));
    }

    @Override
    public List<CollectionTask> findByUnitId(UUID tenantId, UUID unitId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getUnitId, unitId)
                .orderByDesc(CollectionTask::getCreatedAt));
    }

    @Override
    public void insert(CollectionTask task) {
        mapper.insert(task);
    }

    @Override
    public int update(CollectionTask task) {
        return mapper.updateById(task);
    }

    @Override
    public Optional<CollectionTask> findActiveByBillId(UUID tenantId, UUID billId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionTask>()
                        .eq(CollectionTask::getTenantId, tenantId)
                        .eq(CollectionTask::getBillId, billId)
                        .in(CollectionTask::getStatus, CollectionTask.STATUS_ACTIVE, CollectionTask.STATUS_PAUSED)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<CollectionTask> findByBillId(UUID tenantId, UUID billId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getBillId, billId));
    }

    @Override
    public int pauseAllByUnitId(UUID tenantId, UUID unitId, String pausedReason) {
        return mapper.update(null, new LambdaUpdateWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getUnitId, unitId)
                .eq(CollectionTask::getStatus, CollectionTask.STATUS_ACTIVE)
                .set(CollectionTask::getStatus, CollectionTask.STATUS_PAUSED)
                .set(CollectionTask::getPausedReason, pausedReason)
                .set(CollectionTask::getPausedAt, java.time.Instant.now())
                .set(CollectionTask::getUpdatedAt, java.time.Instant.now()));
    }

    @Override
    public int resumeDisputePausedByUnitId(UUID tenantId, UUID unitId) {
        return mapper.update(null, new LambdaUpdateWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getUnitId, unitId)
                .eq(CollectionTask::getStatus, CollectionTask.STATUS_PAUSED)
                .eq(CollectionTask::getPausedReason, "DISPUTE")
                .set(CollectionTask::getStatus, CollectionTask.STATUS_ACTIVE)
                .set(CollectionTask::getPausedReason, null)
                .set(CollectionTask::getPausedAt, null)
                .set(CollectionTask::getUpdatedAt, java.time.Instant.now()));
    }

    @Override
    public int completeByBillId(UUID tenantId, UUID billId) {
        return mapper.update(null, new LambdaUpdateWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getBillId, billId)
                .in(CollectionTask::getStatus, CollectionTask.STATUS_ACTIVE, CollectionTask.STATUS_PAUSED)
                .set(CollectionTask::getStatus, CollectionTask.STATUS_COMPLETED)
                .set(CollectionTask::getUpdatedAt, java.time.Instant.now()));
    }

    @Override
    public int cancelByBillId(UUID tenantId, UUID billId) {
        return mapper.update(null, new LambdaUpdateWrapper<CollectionTask>()
                .eq(CollectionTask::getTenantId, tenantId)
                .eq(CollectionTask::getBillId, billId)
                .in(CollectionTask::getStatus, CollectionTask.STATUS_ACTIVE, CollectionTask.STATUS_PAUSED)
                .set(CollectionTask::getStatus, CollectionTask.STATUS_CANCELLED)
                .set(CollectionTask::getUpdatedAt, java.time.Instant.now()));
    }
}
