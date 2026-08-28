package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.workorder.api.WorkOrderApprovalExecutionService;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.workorder.api.ApprovedWorkOrderAssignment;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;

@Component
public class WorkOrderAssignmentApprovalExecutor implements ApprovalActionExecutor {
    private final WorkOrderApprovalExecutionService workorders;
    private final ObjectMapper objectMapper;
    public WorkOrderAssignmentApprovalExecutor(WorkOrderApprovalExecutionService workorders, ObjectMapper objectMapper) {
        this.workorders = workorders; this.objectMapper = objectMapper;
    }
    @Override public String actionType() { return "WORK_ORDER_ASSIGNMENT"; }
    @Override public void validate(ApprovalActionContext context) { workorders.validateApprovedAssignment(command(context)); }
    @Override public void execute(ApprovalActionContext context) { workorders.executeApprovedAssignment(command(context)); }
    private ApprovedWorkOrderAssignment command(ApprovalActionContext context) {
        try { return new ApprovedWorkOrderAssignment(context.approvalRequestId(), context.tenantId(), context.communityId(), context.targetId(), context.targetVersion(), context.actorId(), context.actorName(), objectMapper.readValue(context.payloadJson(), WorkOrderAssignmentPayload.class)); }
        catch (Exception ex) { throw new IllegalStateException("审批载荷损坏", ex); }
    }
}
