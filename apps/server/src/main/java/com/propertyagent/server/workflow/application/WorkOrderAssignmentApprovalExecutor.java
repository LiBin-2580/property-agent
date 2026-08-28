package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.workorder.api.WorkOrderApprovalExecutionService;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Lazy;

@Component
public class WorkOrderAssignmentApprovalExecutor implements ApprovalActionExecutor {
    private final WorkOrderApprovalExecutionService workorders;
    public WorkOrderAssignmentApprovalExecutor(@Lazy WorkOrderApprovalExecutionService workorders) {
        this.workorders = workorders;
    }
    @Override public String actionType() { return "WORK_ORDER_ASSIGNMENT"; }
    @Override public void validate(ApprovalActionContext context) { workorders.validateApprovedAssignment(context); }
    @Override public void execute(ApprovalActionContext context) { workorders.executeApprovedAssignment(context); }
}
