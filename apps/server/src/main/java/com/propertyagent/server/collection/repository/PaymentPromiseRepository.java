package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.PaymentPromise;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 缴费承诺仓库（collection 模块内部数据访问契约）。
 */
public interface PaymentPromiseRepository {

    List<PaymentPromise> findByTaskId(UUID tenantId, UUID taskId);

    List<PaymentPromise> findByUnitId(UUID tenantId, UUID unitId);

    List<PaymentPromise> findByOwnerAccountId(UUID tenantId, UUID ownerAccountId);

    List<PaymentPromise> findByOwnerAccountId(UUID tenantId, UUID ownerAccountId, long offset, int limit);

    Optional<PaymentPromise> findById(UUID tenantId, UUID id);

    /** 按固定锁序读取承诺行，串行化到期转换与缴费兑现。 */
    Optional<PaymentPromise> findByIdForUpdate(UUID tenantId, UUID id);

    void insert(PaymentPromise promise);

    int update(PaymentPromise promise);

    long countByStatus(UUID tenantId, String status);

    long countByOwnerAccountId(UUID tenantId, UUID ownerAccountId);

    List<PaymentPromise> findByStatus(UUID tenantId, String status, long offset, int limit);

    /** 找到到期未决的承诺（DUE 状态，promisedDate < today）。 */
    List<PaymentPromise> findOverduePromises(UUID tenantId);

    /** 按 billId 查找活跃承诺（RECORDED/DUE）。 */
    List<PaymentPromise> findActiveByBillId(UUID tenantId, UUID billId);
}
