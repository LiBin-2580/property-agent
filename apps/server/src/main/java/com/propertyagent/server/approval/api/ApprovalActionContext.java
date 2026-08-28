package com.propertyagent.server.approval.api;

import java.util.UUID;

public record ApprovalActionContext(UUID approvalRequestId, UUID tenantId, UUID communityId,
        UUID targetId, long targetVersion, UUID actorId, String actorName,
        WorkOrderAssignmentPayload workOrderAssignmentPayload) { }
