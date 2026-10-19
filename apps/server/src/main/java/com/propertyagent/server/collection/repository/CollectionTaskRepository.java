package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.CollectionTask;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 催缴任务仓库（collection 模块内部数据访问契约）。
 */
public interface CollectionTaskRepository {

    Optional<CollectionTask> findById(UUID tenantId, UUID taskId);

    Optional<CollectionTask> lockByIdInCommunity(UUID tenantId, UUID communityId, UUID taskId);

    List<CollectionTask> findByStatus(UUID tenantId, String status, long offset, int limit);

    long countByStatus(UUID tenantId, String status);

    List<CollectionTask> findByUnitId(UUID tenantId, UUID unitId);

    void insert(CollectionTask task);

    int update(CollectionTask task);

    /** 查找与 billId 关联的活跃催缴任务（用于去重）。 */
    Optional<CollectionTask> findActiveByBillId(UUID tenantId, UUID billId);

    /** 查找与 billId 关联的全部催缴任务（账单取消时收集 ID）。 */
    List<CollectionTask> findByBillId(UUID tenantId, UUID billId);

    /** 暂停指定 unit 的全部 ACTIVE 任务（争议触发）。 */
    int pauseAllByUnitId(UUID tenantId, UUID unitId, String pausedReason);

    /** 仅恢复因服务争议暂停的任务。 */
    int resumeDisputePausedByUnitId(UUID tenantId, UUID unitId);

    /** 将指定 billId 的 ACTIVE/PAUSED 任务标记为 COMPLETED（缴清触发）。 */
    int completeByBillId(UUID tenantId, UUID billId);

    /** 将指定 billId 的 ACTIVE/PAUSED 任务标记为 CANCELLED（账单取消触发）。 */
    int cancelByBillId(UUID tenantId, UUID billId);
}
