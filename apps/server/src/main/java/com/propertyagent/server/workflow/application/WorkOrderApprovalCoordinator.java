package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.workflow.api.TaskEnqueueService;

import java.util.UUID;

@Service
public class WorkOrderApprovalCoordinator implements WorkOrderApprovalCoordinationPort {
    private final ApprovalRequestService approvals;
    private final TaskEnqueueService tasks;
    private final ObjectMapper objectMapper;

    public WorkOrderApprovalCoordinator(ApprovalRequestService approvals, TaskEnqueueService tasks, ObjectMapper objectMapper) {
        this.approvals = approvals; this.tasks = tasks; this.objectMapper = objectMapper;
    }

    @Override
    public UUID createAssignmentApproval(UUID tenantId, UUID communityId, UUID workOrderId,
            long targetVersion, String targetSummary, UUID requesterId, String requesterName,
            String reason, WorkOrderAssignmentPayload payload, UUID previousRequestId) {
        UUID id; ApprovalRequestService.Created created;
        try {
            created = approvals.createWorkOrderAssignment(tenantId, communityId, workOrderId,
                    targetVersion, targetSummary, requesterId, requesterName, reason,
                    objectMapper.writeValueAsString(payload), previousRequestId);
            id = created.id();
        } catch (Exception ex) { throw new IllegalStateException("无法序列化派单审批载荷", ex); }
        tasks.enqueueAt("approval_expire", "{\"approvalRequestId\":\"" + id + "\"}", "approval-expire:" + id, created.expiresAt());
        return id;
    }

    @Override
    public void invalidatePending(UUID tenantId, UUID communityId, UUID workOrderId, String reason) {
        approvals.invalidatePendingWorkOrderApprovals(tenantId, communityId, workOrderId, reason);
    }
}
