package com.propertyagent.server.workorder.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 跨模块只读查询（@NamedInterface，供 agentQueryContext 查询工单状态）。
 */
public interface WorkOrderQueryService {

    /** 按工单 ID 查询当前状态（供客服 Agent 工单状态查询）。 */
    Optional<WorkOrderBrief> findBrief(UUID tenantId, UUID communityId, UUID workOrderId);

    record WorkOrderBrief(
            UUID workOrderId,
            UUID communityId,
            String no,
            String status,
            String riskLevel,
            String category,
            UUID unitId
    ) {
    }
}
