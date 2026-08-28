package com.propertyagent.server.workflow.application;

import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import java.time.Instant;

/** Deterministic, tenant-scoped timeout scan. The scan is safe to replay. */
@Component
public class WorkOrderTimeoutTaskHandler implements TaskHandler {
    private final WorkOrderRepository workOrders;
    private final WorkItemService workItems;
    private final ObjectMapper mapper;
    private final TaskEnqueueService tasks;
    public WorkOrderTimeoutTaskHandler(WorkOrderRepository workOrders, WorkItemService workItems, ObjectMapper mapper, TaskEnqueueService tasks) {
        this.workOrders = workOrders; this.workItems = workItems; this.mapper = mapper; this.tasks = tasks;
    }
    @Override public String type() { return "workorder_timeout_scan"; }
    @Override @Transactional public void handle(String payloadJson) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) throw new IllegalStateException("超时扫描缺少租户上下文");
        workOrders.activateContext(ctx.tenantId(), ctx.communityId());
        for (WorkOrderRepository.TimeoutCandidate c : workOrders.findTimeoutCandidates(Instant.now())) {
            String kind = switch (c.status()) {
                case "PENDING_ACCEPTANCE" -> "接单超时";
                case "IN_PROGRESS" -> "预计完成超时";
                default -> "验收超时";
            };
            String key = "wo:" + c.id() + ":timeout:" + c.status() + ":" + c.occurrenceKey();
            workItems.createWorkItemIfAbsent(c.tenantId(), c.communityId(), "WORK_ORDER_TIMEOUT", c.id(), kind, null, key);
        }
        Instant next = Instant.now().plusSeconds(60);
        tasks.enqueueAt(type(), "{}", "workorder-timeout:" + ctx.tenantId() + ":" + ctx.communityId() + ":" + next.getEpochSecond() / 60, next);
    }
}
