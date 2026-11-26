package com.propertyagent.server.workorder.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 跨模块只读查询（@NamedInterface，供 agentQueryContext 查询工单状态）。
 */
public interface WorkOrderQueryService {

    /** Whether this community currently has a work order waiting for assignment. */
    boolean hasPendingAssignment(UUID tenantId, UUID communityId);

    /** 按工单 ID 查询当前状态（供客服 Agent 工单状态查询）。 */
    Optional<WorkOrderBrief> findBrief(UUID tenantId, UUID communityId, UUID workOrderId);

    /** 查询工单全部指派记录（供 Agent 查询历史拒单）。 */
    List<AssignmentRecord> listAssignments(UUID tenantId, UUID workOrderId);

    record WorkOrderBrief(
            UUID workOrderId,
            UUID communityId,
            String no,
            String status,
            String riskLevel,
            String category,
            UUID unitId,
            String unitName,
            String description,
            String contactPhone,
            UUID assignedRepairerId,
            java.time.Instant expectedCompletionAt,
            long version
    ) {
    }

    record AssignmentRecord(
            UUID repairerId,
            String status
    ) {
    }
}
