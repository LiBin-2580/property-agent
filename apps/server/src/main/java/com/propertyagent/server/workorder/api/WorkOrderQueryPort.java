package com.propertyagent.server.workorder.api;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 工单查询公开端口（workorder.api）。
 *
 * <p>供 AgentRunTaskQueryPort 查询工单的维修人员和业主信息，
 * 遵守模块边界：operations/agentbridge 不直查 work_order 表。</p>
 */
public interface WorkOrderQueryPort {

    /**
     * 查询工单的当前维修人员 ID。
     *
     * @param tenantId    租户 ID
     * @param workOrderId 工单 ID
     * @return assigned_repairer_id，不存在返回 empty
     */
    Optional<UUID> findAssignedRepairerId(UUID tenantId, UUID workOrderId);

    /**
     * 查询工单关联房屋的所有有效绑定业主账号 ID 集合。
     *
     * @param tenantId    租户 ID
     * @param workOrderId 工单 ID
     * @return 有效绑定的 owner_account_id 集合，工单不存在返回 empty
     */
    Set<UUID> findOwnerAccountIds(UUID tenantId, UUID workOrderId);
}
