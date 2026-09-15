package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.collection.domain.PaymentPromise;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PaymentPromiseRepositoryImpl implements PaymentPromiseRepository {

    private final PaymentPromiseMapper mapper;

    public PaymentPromiseRepositoryImpl(PaymentPromiseMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<PaymentPromise> findByTaskId(UUID tenantId, UUID taskId) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getTaskId, taskId)
                .orderByDesc(PaymentPromise::getCreatedAt));
    }

    @Override
    public List<PaymentPromise> findByUnitId(UUID tenantId, UUID unitId) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getUnitId, unitId)
                .orderByDesc(PaymentPromise::getCreatedAt));
    }

    @Override
    public List<PaymentPromise> findByOwnerAccountId(UUID tenantId, UUID ownerAccountId) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getOwnerAccountId, ownerAccountId)
                .orderByDesc(PaymentPromise::getCreatedAt));
    }

    @Override
    public List<PaymentPromise> findByOwnerAccountId(UUID tenantId, UUID ownerAccountId, long offset, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getOwnerAccountId, ownerAccountId)
                .orderByDesc(PaymentPromise::getCreatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countByOwnerAccountId(UUID tenantId, UUID ownerAccountId) {
        return mapper.selectCount(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getOwnerAccountId, ownerAccountId));
    }

    @Override
    public List<PaymentPromise> findByStatus(UUID tenantId, String status, long offset, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getStatus, status)
                .orderByDesc(PaymentPromise::getCreatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countByStatus(UUID tenantId, String status) {
        return mapper.selectCount(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getStatus, status));
    }

    @Override
    public Optional<PaymentPromise> findById(UUID tenantId, UUID id) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                        .eq(PaymentPromise::getTenantId, tenantId)
                        .eq(PaymentPromise::getId, id)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<PaymentPromise> findByIdForUpdate(UUID tenantId, UUID id) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                        .eq(PaymentPromise::getTenantId, tenantId)
                        .eq(PaymentPromise::getId, id)
                        .last("FOR UPDATE"))
                .stream().findFirst();
    }

    @Override
    public void insert(PaymentPromise promise) {
        mapper.insert(promise);
    }

    @Override
    public int update(PaymentPromise promise) {
        return mapper.updateById(promise);
    }

    @Override
    public List<PaymentPromise> findOverduePromises(UUID tenantId) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getStatus, PaymentPromise.STATUS_RECORDED)
                .lt(PaymentPromise::getPromisedDate, java.time.LocalDate.now()));
    }

    @Override
    public List<PaymentPromise> findActiveByBillId(UUID tenantId, UUID billId) {
        return mapper.selectList(new LambdaQueryWrapper<PaymentPromise>()
                .eq(PaymentPromise::getTenantId, tenantId)
                .eq(PaymentPromise::getBillId, billId)
                .in(PaymentPromise::getStatus, PaymentPromise.STATUS_RECORDED, PaymentPromise.STATUS_DUE));
    }
}
