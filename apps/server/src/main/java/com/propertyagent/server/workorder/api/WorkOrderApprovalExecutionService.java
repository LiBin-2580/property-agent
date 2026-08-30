package com.propertyagent.server.workorder.api;

public interface WorkOrderApprovalExecutionService {
    void validateApprovedAssignment(ApprovedWorkOrderAssignment command);
    void executeApprovedAssignment(ApprovedWorkOrderAssignment command);
}
