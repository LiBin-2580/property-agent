package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Service
public class WorkOrderApprovalCoordinator implements WorkOrderApprovalCoordinationPort {
    private final ApprovalRequestService approvals;
    private final ScheduledScanEnqueuer scans;
    private final ObjectMapper objectMapper;

    public WorkOrderApprovalCoordinator(ApprovalRequestService approvals, ScheduledScanEnqueuer scans, ObjectMapper objectMapper) {
        this.approvals = approvals; this.scans = scans; this.objectMapper = objectMapper;
    }

    @Override
    public UUID createAssignmentApproval(UUID tenantId, UUID communityId, UUID workOrderId,
            long targetVersion, String targetSummary, UUID requesterId, String requesterName,
            String reason, WorkOrderAssignmentPayload payload, UUID previousRequestId) {
        UUID id;
        try {
            id = approvals.createWorkOrderAssignment(tenantId, communityId, workOrderId,
                    targetVersion, targetSummary, requesterId, requesterName, reason,
                    objectMapper.writeValueAsString(payload), previousRequestId).id();
        } catch (Exception ex) { throw new IllegalStateException("无法序列化派单审批载荷", ex); }
        scans.ensureApprovalExpireScan();
        return id;
    }

    @Override
    public void invalidatePending(UUID tenantId, UUID communityId, UUID workOrderId, String reason) {
        approvals.invalidatePendingWorkOrderApprovals(tenantId, communityId, workOrderId, reason);
    }
}
