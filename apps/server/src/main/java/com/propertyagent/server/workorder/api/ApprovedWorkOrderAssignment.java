package com.propertyagent.server.workorder.api;
import java.util.UUID;
public record ApprovedWorkOrderAssignment(UUID approvalRequestId, UUID tenantId, UUID communityId, UUID targetId, long targetVersion, UUID actorId, String actorName, WorkOrderAssignmentPayload payload) { }
