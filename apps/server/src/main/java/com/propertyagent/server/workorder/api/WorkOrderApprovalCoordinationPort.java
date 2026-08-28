package com.propertyagent.server.workorder.api;

import com.propertyagent.server.approval.api.WorkOrderAssignmentPayload;
import java.util.UUID;

/** workorder 定义、workflow 实现的审批协调端口，避免 workorder 直接依赖 approval。 */
public interface WorkOrderApprovalCoordinationPort {
    UUID createAssignmentApproval(UUID tenantId, UUID communityId, UUID workOrderId, long targetVersion,
            String targetSummary, UUID requesterId, String requesterName, String reason,
            WorkOrderAssignmentPayload payload, UUID previousRequestId);
    void invalidatePending(UUID tenantId, UUID communityId, UUID workOrderId, String reason);
}
