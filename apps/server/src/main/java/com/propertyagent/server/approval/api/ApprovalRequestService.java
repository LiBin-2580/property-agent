package com.propertyagent.server.approval.api;

import java.time.Instant;
import java.util.UUID;

/** 审批模块对外能力：工单只负责请求 L2，审批模块负责生命周期。 */
public interface ApprovalRequestService {
    record Created(UUID id) { }
    Created createWorkOrderAssignment(UUID tenantId, UUID communityId, UUID targetId, long targetVersion,
            String targetSummary, UUID requesterId, String requesterName, String reason,
            WorkOrderAssignmentPayload payload, UUID previousRequestId);
    void invalidatePendingWorkOrderApprovals(UUID tenantId, UUID communityId, UUID workOrderId, String reason);
    int expireCurrentTenant(Instant now);
}
