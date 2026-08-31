package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.ServiceDispute;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 服务争议仓库（collection 模块内部数据访问契约）。
 */
public interface ServiceDisputeRepository {

    List<ServiceDispute> findByUnitId(UUID tenantId, UUID unitId);

    Optional<ServiceDispute> findById(UUID tenantId, UUID id);

    void insert(ServiceDispute dispute);

    int update(ServiceDispute dispute);

    /** 查找指定 unit 的 OPEN 状态争议（用于暂停检查）。 */
    Optional<ServiceDispute> findOpenByUnitId(UUID tenantId, UUID unitId);

    /** 按关联工单 ID 查找争议（工单关闭时自动标记 SERVICE_RESOLVED）。 */
    Optional<ServiceDispute> findByWorkOrderId(UUID tenantId, UUID workOrderId);

    /** 按状态列表分页查询。 */
    List<ServiceDispute> findByStatuses(UUID tenantId, List<String> statuses, long offset, int limit);

    long countByStatuses(UUID tenantId, List<String> statuses);
}
