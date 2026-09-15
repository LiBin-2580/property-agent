package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.collection.domain.ServiceDispute;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

@Repository
public class ServiceDisputeRepositoryImpl implements ServiceDisputeRepository {

    private final ServiceDisputeMapper mapper;

    public ServiceDisputeRepositoryImpl(ServiceDisputeMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<ServiceDispute> findByUnitId(UUID tenantId, UUID unitId) {
        return mapper.selectList(new LambdaQueryWrapper<ServiceDispute>()
                .eq(ServiceDispute::getTenantId, tenantId)
                .eq(ServiceDispute::getUnitId, unitId)
                .orderByDesc(ServiceDispute::getCreatedAt));
    }

    @Override
    public Optional<ServiceDispute> findById(UUID tenantId, UUID id) {
        return mapper.selectList(new LambdaQueryWrapper<ServiceDispute>()
                        .eq(ServiceDispute::getTenantId, tenantId)
                        .eq(ServiceDispute::getId, id)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public void insert(ServiceDispute dispute) {
        mapper.insert(dispute);
    }

    @Override
    public int update(ServiceDispute dispute) {
        return mapper.updateById(dispute);
    }

    @Override
    public int closeRecoveryPending(UUID tenantId, UUID disputeId, long expectedVersion,
                                    String decidedBy, Instant decidedAt) {
        return mapper.update(null, new LambdaUpdateWrapper<ServiceDispute>()
                .eq(ServiceDispute::getTenantId, tenantId)
                .eq(ServiceDispute::getId, disputeId)
                .eq(ServiceDispute::getStatus, ServiceDispute.STATUS_RECOVERY_PENDING)
                .eq(ServiceDispute::getVersion, expectedVersion)
                .set(ServiceDispute::getStatus, ServiceDispute.STATUS_CLOSED)
                .set(ServiceDispute::getDecisionOutcome, "APPROVED")
                .set(ServiceDispute::getDecidedBy, decidedBy)
                .set(ServiceDispute::getDecidedAt, decidedAt)
                .set(ServiceDispute::getUpdatedAt, decidedAt)
                .set(ServiceDispute::getVersion, expectedVersion + 1));
    }

    @Override
    public Optional<ServiceDispute> findOpenByUnitId(UUID tenantId, UUID unitId) {
        return mapper.selectList(new LambdaQueryWrapper<ServiceDispute>()
                        .eq(ServiceDispute::getTenantId, tenantId)
                        .eq(ServiceDispute::getUnitId, unitId)
                        .in(ServiceDispute::getStatus,
                                ServiceDispute.STATUS_OPEN,
                                ServiceDispute.STATUS_SERVICE_RESOLVED,
                                ServiceDispute.STATUS_RECOVERY_PENDING)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<ServiceDispute> findByWorkOrderId(UUID tenantId, UUID workOrderId) {
        return mapper.selectList(new LambdaQueryWrapper<ServiceDispute>()
                        .eq(ServiceDispute::getTenantId, tenantId)
                        .eq(ServiceDispute::getRelatedWorkOrderId, workOrderId)
                        .eq(ServiceDispute::getStatus, ServiceDispute.STATUS_OPEN)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<ServiceDispute> findByStatuses(UUID tenantId, List<String> statuses, long offset, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<ServiceDispute>()
                .eq(ServiceDispute::getTenantId, tenantId)
                .in(ServiceDispute::getStatus, statuses)
                .orderByDesc(ServiceDispute::getCreatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countByStatuses(UUID tenantId, List<String> statuses) {
        return mapper.selectCount(new LambdaQueryWrapper<ServiceDispute>()
                .eq(ServiceDispute::getTenantId, tenantId)
                .in(ServiceDispute::getStatus, statuses));
    }
}
