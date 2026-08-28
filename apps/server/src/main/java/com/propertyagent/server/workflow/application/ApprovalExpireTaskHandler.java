package com.propertyagent.server.workflow.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;

@Component
public class ApprovalExpireTaskHandler implements TaskHandler {
    private final ApprovalRequestService approvals;
    private final ObjectMapper objectMapper;
    public ApprovalExpireTaskHandler(ApprovalRequestService approvals, ObjectMapper objectMapper) { this.approvals = approvals; this.objectMapper = objectMapper; }
    @Override public String type() { return "approval_expire"; }
    @Override public void handle(String payloadJson) {
        try { UUID id = UUID.fromString(String.valueOf(objectMapper.readValue(payloadJson, java.util.Map.class).get("approvalRequestId"))); TenantContext c = TenantContext.current(); approvals.expireApproval(c.tenantId(), c.communityId(), id, Instant.now()); }
        catch (Exception ex) { throw new IllegalStateException("审批过期任务载荷无效", ex); }
    }
}
