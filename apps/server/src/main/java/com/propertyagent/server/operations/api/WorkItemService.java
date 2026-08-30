package com.propertyagent.server.operations.api;

import java.util.UUID;
import java.util.Optional;

/**
 * 工单服务接口（@NamedInterface，供 agentCreateWorkItem 工具调用）。
 *
 * <p>M4-2 只定义接口，M4-3 实现持久化（表 V13 + 持久化）。
 * M4-2 阶段 agentCreateWorkItem 端点实现门禁与参数校验，成功路径调用接口并登记 TODO 注释。</p>
 */
public interface WorkItemService {

    /**
     * 创建工单。
     *
     * @param tenantId     租户 ID
     * @param communityId  小区 ID
     * @param type         工单类型（CONVERSATION/WORK_ORDER_INSPECTION/COLLECTION/APPROVAL/FAILED_TASK/L3_CASE/AGENT_RECOVERY）
     * @param objectId     关联对象 ID（可空）
     * @param summary      材料摘要
     * @param assignedToId 指派人 ID（可空）
     * @return 工单 ID
     */
    UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                        UUID objectId, String summary, UUID assignedToId);

    UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                        UUID objectId, String summary, UUID assignedToId, String businessKey);

    UUID createWorkItemIfAbsent(UUID tenantId, UUID communityId, String type,
                                UUID objectId, String summary, UUID assignedToId, String businessKey);

    Optional<UUID> findByBusinessKey(UUID tenantId, String businessKey);
}
