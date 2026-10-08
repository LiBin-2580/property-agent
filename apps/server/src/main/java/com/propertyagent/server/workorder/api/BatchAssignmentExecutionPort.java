package com.propertyagent.server.workorder.api;

import java.util.List;
import java.util.UUID;

/**
 * workflow 批量派单任务处理器调用的执行端口（P016-B01-C03）。
 *
 * <p>由 workorder 实现：任务处理器只负责解码载荷、识别终态批次与 tombstone 重投；
 * 批次状态读取和续跑始终由 workorder 在可信租户上下文内完成，
 * 处理器不接触批次表或工单仓储。</p>
 */
public interface BatchAssignmentExecutionPort {

    /** 读取批次状态；批次在信任域内不可见时返回 null。 */
    String findBatchStatus(UUID tenantId, UUID communityId, UUID batchId);

    /** 按已登记项续跑批次：跳过终态项、处理 PENDING 项，必要时在同一事务完成批次。 */
    void resumeBatch(UUID tenantId, UUID communityId, UUID batchId, List<BatchAssignmentItemCommand> items);
}
