package com.propertyagent.server.workorder.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.BatchAssignmentItemCommand;
import com.propertyagent.server.workorder.dto.WorkOrderDtos;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** 每个批量工单项独立提交派单、幂等快照、审计和结果。 */
@Service
public class BatchWorkOrderAssignmentItemExecutor {
    private final JdbcTemplate jdbc;
    private final WorkOrderRepository repository;
    private final WorkOrderApplicationService workOrders;
    private final ApplicationEventPublisher events;

    public BatchWorkOrderAssignmentItemExecutor(JdbcTemplate jdbc, WorkOrderRepository repository,
            WorkOrderApplicationService workOrders, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.repository = repository;
        this.workOrders = workOrders;
        this.events = events;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void execute(TenantContext ctx, UUID batchId, BatchWorkOrderAssignmentService.StoredItem stored,
            BatchAssignmentItemCommand item) {
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        workOrders.assignWorkOrderForBatch(item.workOrderId(), item.version(),
                item.itemIdempotencyKey(), stored.requestHash(),
                new WorkOrderDtos.AssignmentRequest(null, item.expectedCompletionAt(), item.reason(), null));
        events.publishEvent(audit(ctx, batchId, stored, AuditEventService.RESULT_SUCCESS,
                "BATCH_WORK_ORDER_ASSIGNED", "PENDING_ASSIGNMENT", "PENDING_ACCEPTANCE"));
        int updated = jdbc.update("UPDATE work_order_assignment_batch_item SET status='SUCCEEDED',completed_at=now() "
                        + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND position=? AND status='PENDING'",
                ctx.tenantId(), ctx.communityId(), batchId, stored.position());
        if (updated != 1) throw new IllegalStateException("批量工单项已被其他执行器处理");
    }

    /** 已分类业务拒绝在独立事务里记录失败审计和终态；审计失败会一并回滚，保留 PENDING。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(TenantContext ctx, UUID batchId, BatchWorkOrderAssignmentService.StoredItem stored,
            String code, String safeDetail) {
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        int idemUpdated = jdbc.update("UPDATE idempotency_record SET status='COMPLETED',response='{\"batchItemFailed\":true}'::jsonb "
                        + "WHERE tenant_id=? AND key=? AND request_hash=? AND status='RUNNING'",
                ctx.tenantId(), stored.itemKey(), stored.requestHash());
        if (idemUpdated != 1) throw new IllegalStateException("逐项幂等记录状态异常");
        events.publishEvent(audit(ctx, batchId, stored, AuditEventService.RESULT_REJECTED,
                "BATCH_WORK_ORDER_ASSIGNMENT_REJECTED", null, null));
        int updated = jdbc.update("UPDATE work_order_assignment_batch_item SET status='FAILED',error_code=?,error_detail=?,completed_at=now() "
                        + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND position=? AND status='PENDING'",
                code, safeDetail, ctx.tenantId(), ctx.communityId(), batchId, stored.position());
        if (updated != 1) throw new IllegalStateException("批量工单项已被其他执行器处理");
    }

    private OperationsEvent audit(TenantContext ctx, UUID batchId,
            BatchWorkOrderAssignmentService.StoredItem item, String result, String action,
            String fromState, String toState) {
        return new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), Instant.now(),
                AuditEventService.DOMAIN_WORK_ORDER, AuditEventService.ACTOR_STAFF, ctx.operatorId(), "物业管理员",
                null, action, null, "work_order", item.workOrderId(), fromState, toState, result,
                null, batchId.toString(), Map.of("batchItemPosition", item.position()));
    }
}
