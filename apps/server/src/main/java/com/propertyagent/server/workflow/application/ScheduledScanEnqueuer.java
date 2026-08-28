package com.propertyagent.server.workflow.application;

import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import com.propertyagent.server.workflow.api.TaskQueryService;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
public class ScheduledScanEnqueuer {
    private final TaskEnqueueService tasks; private final TaskQueryService queries;
    public ScheduledScanEnqueuer(TaskEnqueueService tasks, TaskQueryService queries) { this.tasks=tasks;this.queries=queries; }
    public void ensureApprovalExpireScan() {
        TenantContext c=TenantContext.current(); if(c==null)return;
        String window=Instant.now().truncatedTo(ChronoUnit.HOURS).toString();
        String key="approval_expire_scan:"+c.tenantId()+":"+c.communityId()+":"+window;
        if(queries.findLatestByBusinessKey(c.tenantId(),key).isEmpty()) tasks.enqueue("approval_expire_scan","{}",key);
    }
}
