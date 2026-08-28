package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.springframework.stereotype.Component;
import java.time.Instant;

@Component
public class ApprovalExpireTaskHandler implements TaskHandler {
    private final ApprovalRequestService approvals;
    public ApprovalExpireTaskHandler(ApprovalRequestService approvals) { this.approvals = approvals; }
    @Override public String type() { return "approval_expire_scan"; }
    @Override public void handle(String payloadJson) { approvals.expireCurrentTenant(Instant.now()); }
}
