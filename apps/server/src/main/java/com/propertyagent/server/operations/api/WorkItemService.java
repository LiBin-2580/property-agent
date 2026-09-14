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
     * 创建工单（无歧义类型：CONVERSATION, WORK_ORDER_INSPECTION, WORK_ORDER_TIMEOUT, COLLECTION, AGENT_RECOVERY）。
     */
    UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                        UUID objectId, String summary, UUID assignedToId);

    UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                        UUID objectId, String summary, UUID assignedToId, String businessKey);

    /**
     * 创建工单（共享类型必须传可信 businessDomain：L3_CASE/APPROVAL/FAILED_TASK）。
     */
    UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                        UUID objectId, String summary, UUID assignedToId, String businessKey,
                        String businessDomain);

    UUID createWorkItemIfAbsent(UUID tenantId, UUID communityId, String type,
                                UUID objectId, String summary, UUID assignedToId, String businessKey);

    /**
     * 幂等创建工单（共享类型必须传可信 businessDomain）。
     */
    UUID createWorkItemIfAbsent(UUID tenantId, UUID communityId, String type,
                                UUID objectId, String summary, UUID assignedToId, String businessKey,
                                String businessDomain);

    Optional<UUID> findByBusinessKey(UUID tenantId, String businessKey);

    /** 系统事实已经消除待办原因时，幂等完成仍处于活跃状态的 WorkItem。 */
    boolean completeIfActive(UUID tenantId, UUID workItemId, String reason);
}
