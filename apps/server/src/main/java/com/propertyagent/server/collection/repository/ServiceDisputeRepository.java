package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.ServiceDispute;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

/**
 * 服务争议仓库（collection 模块内部数据访问契约）。
 */
public interface ServiceDisputeRepository {

    List<ServiceDispute> findByUnitId(UUID tenantId, UUID unitId);

    Optional<ServiceDispute> findById(UUID tenantId, UUID id);

    void insert(ServiceDispute dispute);

    int update(ServiceDispute dispute);

    /** 仅允许指定版本的 RECOVERY_PENDING 原子进入 CLOSED。 */
    int closeRecoveryPending(UUID tenantId, UUID disputeId, long expectedVersion,
                             String decidedBy, Instant decidedAt);

    /** 任一未 CLOSED 争议；用于房屋级催缴暂停门禁。 */
    Optional<ServiceDispute> findOpenByUnitId(UUID tenantId, UUID unitId);

    /** 按关联工单 ID 查找争议（工单关闭时自动标记 SERVICE_RESOLVED）。 */
    Optional<ServiceDispute> findByWorkOrderId(UUID tenantId, UUID workOrderId);

    /** 按状态列表分页查询。 */
    List<ServiceDispute> findByStatuses(UUID tenantId, List<String> statuses, long offset, int limit);

    long countByStatuses(UUID tenantId, List<String> statuses);
}
