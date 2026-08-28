package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.approval.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class WorkOrderApprovalCoordinator implements WorkOrderApprovalCoordinationPort {
    private final ApprovalRequestService approvals;
    private final ScheduledScanEnqueuer scans;

    public WorkOrderApprovalCoordinator(ApprovalRequestService approvals, ScheduledScanEnqueuer scans) {
        this.approvals = approvals; this.scans = scans;
    }

    @Override
    public UUID createAssignmentApproval(UUID tenantId, UUID communityId, UUID workOrderId,
            long targetVersion, String targetSummary, UUID requesterId, String requesterName,
            String reason, WorkOrderAssignmentPayload payload, UUID previousRequestId) {
        UUID id = approvals.createWorkOrderAssignment(tenantId, communityId, workOrderId,
                targetVersion, targetSummary, requesterId, requesterName, reason, payload,
                previousRequestId).id();
        scans.ensureApprovalExpireScan();
        return id;
    }

    @Override
    public void invalidatePending(UUID tenantId, UUID communityId, UUID workOrderId, String reason) {
        approvals.invalidatePendingWorkOrderApprovals(tenantId, communityId, workOrderId, reason);
    }
}
