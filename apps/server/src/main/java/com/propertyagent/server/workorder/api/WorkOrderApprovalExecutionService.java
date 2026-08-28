package com.propertyagent.server.workorder.api;

import com.propertyagent.server.approval.api.ApprovalActionContext;

public interface WorkOrderApprovalExecutionService {
    void validateApprovedAssignment(ApprovalActionContext context);
    void executeApprovedAssignment(ApprovalActionContext context);
}
