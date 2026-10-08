package com.propertyagent.server.workorder.application;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.BatchAssignmentExecutionPort;
import com.propertyagent.server.workorder.api.BatchAssignmentItemCommand;
import com.propertyagent.server.workorder.api.BatchAssignmentPayload;
import com.propertyagent.server.workorder.api.BatchAssignmentTaskPort;
import com.propertyagent.server.workorder.dto.BatchWorkOrderAssignmentDtos;
import com.propertyagent.server.workorder.dto.WorkOrderDtos;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 批量派单登记、批次协调与结果查询。
 *
 * <p>任务平台能力通过 {@link BatchAssignmentTaskPort}（workflow 实现）取得；
 * 批次状态读取与续跑通过 {@link BatchAssignmentExecutionPort} 暴露给 workflow
 * 的任务处理器，模块依赖保持 workflow → workorder.api 单向（System Design §5.2）。</p>
 */
@Service
public class BatchWorkOrderAssignmentService implements BatchAssignmentExecutionPort {
    private static final String RUNNING = "RUNNING";
    private static final String COMPLETED = "COMPLETED";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkOrderRepository repository;
    private final BatchWorkOrderAssignmentItemExecutor itemExecutor;
    private final BatchAssignmentTaskPort taskPort;

    public BatchWorkOrderAssignmentService(JdbcTemplate jdbc, ObjectMapper mapper,
            WorkOrderRepository repository, BatchWorkOrderAssignmentItemExecutor itemExecutor,
            BatchAssignmentTaskPort taskPort) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.repository = repository;
        this.itemExecutor = itemExecutor;
        this.taskPort = taskPort;
    }

    /** 先原子登记完整批次、逐项和逐项幂等键；此事务结束后才开始业务副作用。 */
    @Transactional
    public Registration register(String batchKey, BatchWorkOrderAssignmentDtos.Request request) {
        TenantContext ctx = requireManager();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        validate(batchKey, request);
        String batchHash = hashJson(request);
        List<BatchAssignmentItemCommand> commands = request.items().stream()
                .map(item -> new BatchAssignmentItemCommand(item.workOrderId(), item.version(),
                        item.itemIdempotencyKey(), item.reason(), item.expectedCompletionAt()))
                .toList();

        jdbc.update("DELETE FROM work_order_assignment_batch WHERE tenant_id=? AND community_id=? AND status='COMPLETED' AND expires_at<=now()",
                ctx.tenantId(), ctx.communityId());
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT batch_id,request_hash FROM work_order_assignment_batch WHERE tenant_id=? AND idempotency_key=?",
                ctx.tenantId(), batchKey);
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            if (!batchHash.equals(String.valueOf(row.get("request_hash")))) {
                throw conflict("IDEMPOTENCY_CONFLICT", "批次幂等键已用于不同请求", (UUID) row.get("batch_id"));
            }
            return new Registration((UUID) row.get("batch_id"), false);
        }

        UUID batchId = UUID.randomUUID();
        try {
            int inserted = jdbc.update("INSERT INTO work_order_assignment_batch(tenant_id,community_id,batch_id,idempotency_key,request_hash,requested_by,status,expires_at) "
                            + "VALUES(?,?,?,?,?,?,'RUNNING',NULL) ON CONFLICT (tenant_id,idempotency_key) DO NOTHING",
                    ctx.tenantId(), ctx.communityId(), batchId, batchKey, batchHash, ctx.operatorId());
            if (inserted == 0) {
                List<Map<String, Object>> raced = jdbc.queryForList(
                        "SELECT batch_id,request_hash FROM work_order_assignment_batch WHERE tenant_id=? AND idempotency_key=?",
                        ctx.tenantId(), batchKey);
                if (raced.size() != 1) throw conflict("IDEMPOTENCY_CONFLICT", "批次键冲突", null);
                Map<String, Object> row = raced.get(0);
                if (!batchHash.equals(String.valueOf(row.get("request_hash")))) {
                    throw conflict("IDEMPOTENCY_CONFLICT", "批次幂等键已用于不同请求", (UUID) row.get("batch_id"));
                }
                return new Registration((UUID) row.get("batch_id"), false);
            }
            for (int i = 0; i < commands.size(); i++) {
                BatchAssignmentItemCommand item = commands.get(i);
                String itemHash = hashJson(item);
                int claimed = jdbc.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at) "
                                + "VALUES(?,?,?,'RUNNING',now(),?) ON CONFLICT (tenant_id,key) DO UPDATE "
                                + "SET request_hash=EXCLUDED.request_hash,status='RUNNING',response=NULL,created_at=now(),expires_at=EXCLUDED.expires_at "
                                + "WHERE idempotency_record.expires_at<=now()",
                        ctx.tenantId(), item.itemIdempotencyKey(), itemHash, java.sql.Timestamp.from(Instant.now().plusSeconds(24 * 60 * 60)));
                if (claimed != 1) {
                    throw conflict("IDEMPOTENCY_CONFLICT", "逐项幂等键在保留期内已使用", null);
                }
                jdbc.update("INSERT INTO work_order_assignment_batch_item(tenant_id,community_id,batch_id,position,work_order_id,requested_version,item_idempotency_key,request_hash,status,expires_at) "
                                + "VALUES(?,?,?,?,?,?,?,?, 'PENDING',NULL)",
                        ctx.tenantId(), ctx.communityId(), batchId, i, item.workOrderId(), item.version(),
                        item.itemIdempotencyKey(), itemHash);
            }
            taskPort.enqueueAssignmentTask(batchId, mapper.writeValueAsString(
                    new BatchAssignmentPayload("v1", batchId, commands)));
        } catch (DuplicateKeyException ex) {
            throw conflict("IDEMPOTENCY_CONFLICT", "批次或逐项幂等键已使用", null);
        }
        return new Registration(batchId, true);
    }

    /**
     * 供 workflow 任务处理器调用：以批次发起人身份在可信租户上下文内续跑。
     *
     * <p>批次头锁在本事务持有；逐项由独立事务提交，进程退出后可从 PENDING 项续跑。</p>
     */
    @Override
    @Transactional
    public void resumeBatch(UUID tenantId, UUID communityId, UUID batchId, List<BatchAssignmentItemCommand> items) {
        repository.activateContext(tenantId, communityId);
        Authentication original = SecurityContextHolder.getContext().getAuthentication();
        try {
            UUID requestedBy = jdbc.queryForObject("SELECT requested_by FROM work_order_assignment_batch "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=?",
                    UUID.class, tenantId, communityId, batchId);
            UsernamePasswordAuthenticationToken execution = new UsernamePasswordAuthenticationToken(
                    "batch-worker", null, List.of(new SimpleGrantedAuthority("ROLE-001")));
            execution.setDetails(new TenantContext(tenantId, communityId, requestedBy));
            SecurityContextHolder.getContext().setAuthentication(execution);
            resume(batchId, items);
        } finally {
            if (original == null) SecurityContextHolder.clearContext();
            else SecurityContextHolder.getContext().setAuthentication(original);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public String findBatchStatus(UUID tenantId, UUID communityId, UUID batchId) {
        repository.activateContext(tenantId, communityId);
        return jdbc.query("SELECT status FROM work_order_assignment_batch "
                        + "WHERE tenant_id=? AND community_id=? AND batch_id=?",
                rs -> rs.next() ? rs.getString(1) : null, tenantId, communityId, batchId);
    }

    /** 协调器主体：头锁 + 逐项续跑；完成时设置统一过期时间并清理 payload。 */
    private void resume(UUID batchId, List<BatchAssignmentItemCommand> items) {
        TenantContext ctx = requireManager();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        BatchHeader header;
        try {
            header = jdbc.queryForObject("SELECT status,created_at,completed_at,expires_at FROM work_order_assignment_batch "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND (expires_at IS NULL OR expires_at>now()) FOR UPDATE NOWAIT",
                    (rs, rowNum) -> header(rs), ctx.tenantId(), ctx.communityId(), batchId);
        } catch (org.springframework.dao.EmptyResultDataAccessException ex) {
            throw notFound();
        } catch (DataAccessException ex) {
            if (hasSqlState(ex, "55P03")) {
                throw conflict("TASK_IN_PROGRESS", "批次正在处理中，请查询进度", batchId);
            }
            throw ex;
        }

        if (COMPLETED.equals(header.status())) return;
        List<StoredItem> storedItems = jdbc.query("SELECT position,work_order_id,item_idempotency_key,request_hash,status,error_code,error_detail "
                        + "FROM work_order_assignment_batch_item WHERE tenant_id=? AND community_id=? AND batch_id=? ORDER BY position",
                (rs, rowNum) -> new StoredItem(rs.getInt("position"), rs.getObject("work_order_id", UUID.class),
                        rs.getString("item_idempotency_key"), rs.getString("request_hash"), rs.getString("status"),
                        rs.getString("error_code"), rs.getString("error_detail")),
                ctx.tenantId(), ctx.communityId(), batchId);
        if (storedItems.size() != items.size()) {
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "原始请求与已登记批次不匹配");
        }
        for (StoredItem stored : storedItems) {
            if (!"PENDING".equals(stored.status())) continue;
            BatchAssignmentItemCommand item = items.get(stored.position());
            if (!stored.workOrderId().equals(item.workOrderId())
                    || !stored.itemKey().equals(item.itemIdempotencyKey())
                    || !stored.requestHash().equals(hashJson(item))) {
                throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "原始请求与已登记批次不匹配");
            }
            try {
                itemExecutor.execute(ctx, batchId, stored, item);
            } catch (BusinessException ex) {
                if (!Set.of("NOT_FOUND", "VERSION_CONFLICT", "STATE_CONFLICT").contains(ex.getCode())) throw ex;
                itemExecutor.recordFailure(ctx, batchId, stored, ex.getCode(), safeDetail(ex.getCode()));
            }
        }
        int pending = jdbc.queryForObject("SELECT count(*) FROM work_order_assignment_batch_item "
                        + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND status='PENDING'",
                Integer.class, ctx.tenantId(), ctx.communityId(), batchId);
        if (pending == 0) {
            BatchHeader completed = jdbc.queryForObject("UPDATE work_order_assignment_batch "
                            + "SET status='COMPLETED',completed_at=now(),expires_at=now()+interval '24 hours' "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND status='RUNNING' "
                            + "RETURNING status,created_at,completed_at,expires_at",
                    (rs, rowNum) -> header(rs),
                    ctx.tenantId(), ctx.communityId(), batchId);
            jdbc.update("UPDATE work_order_assignment_batch_item SET expires_at=? "
                    + "WHERE tenant_id=? AND community_id=? AND batch_id=?",
                    java.sql.Timestamp.from(completed.expiresAt()), ctx.tenantId(), ctx.communityId(), batchId);
            taskPort.scrubAssignmentPayloads(ctx.tenantId(), ctx.communityId(), batchId);
        }
    }

    @Transactional(readOnly = true)
    public BatchWorkOrderAssignmentDtos.Response get(UUID batchId) {
        TenantContext ctx = requireManager();
        repository.activateContext(ctx.tenantId(), ctx.communityId());
        try {
            BatchHeader header = jdbc.queryForObject("SELECT status,created_at,completed_at,expires_at FROM work_order_assignment_batch "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND (expires_at IS NULL OR expires_at>now())",
                    (rs, rowNum) -> header(rs), ctx.tenantId(), ctx.communityId(), batchId);
            return response(batchId, header, ctx);
        } catch (org.springframework.dao.EmptyResultDataAccessException ex) {
            throw notFound();
        }
    }

    private BatchWorkOrderAssignmentDtos.Response response(UUID batchId, BatchHeader header, TenantContext ctx) {
        List<StoredItem> rows = jdbc.query("SELECT position,work_order_id,item_idempotency_key,request_hash,status,error_code,error_detail "
                        + "FROM work_order_assignment_batch_item WHERE tenant_id=? AND community_id=? AND batch_id=? ORDER BY position",
                (rs, rowNum) -> new StoredItem(rs.getInt("position"), rs.getObject("work_order_id", UUID.class),
                        rs.getString("item_idempotency_key"), rs.getString("request_hash"), rs.getString("status"),
                        rs.getString("error_code"), rs.getString("error_detail")),
                ctx.tenantId(), ctx.communityId(), batchId);
        List<BatchWorkOrderAssignmentDtos.ItemResult> results = new ArrayList<>(rows.size());
        for (StoredItem row : rows) {
            WorkOrderDtos.WorkOrderResponse workOrder = null;
            BatchWorkOrderAssignmentDtos.ItemError error = null;
            if ("SUCCEEDED".equals(row.status())) {
                String json = jdbc.queryForObject("SELECT response::text FROM idempotency_record WHERE tenant_id=? AND key=?",
                        String.class, ctx.tenantId(), row.itemKey());
                try { workOrder = mapper.readValue(json, WorkOrderDtos.WorkOrderResponse.class); }
                catch (Exception ex) { throw new IllegalStateException("批次逐项响应快照无效", ex); }
            } else if ("FAILED".equals(row.status())) {
                int http = "NOT_FOUND".equals(row.errorCode()) ? 404 : 409;
                error = new BatchWorkOrderAssignmentDtos.ItemError("about:blank", "工单未能派单", http,
                        row.errorDetail(), row.errorCode());
            }
            results.add(new BatchWorkOrderAssignmentDtos.ItemResult(row.workOrderId(), row.status(), workOrder, error));
        }
        return new BatchWorkOrderAssignmentDtos.Response(batchId, header.status(), results,
                header.createdAt(), header.completedAt(), header.expiresAt());
    }

    private void validate(String batchKey, BatchWorkOrderAssignmentDtos.Request request) {
        if (batchKey == null || batchKey.isBlank() || batchKey.length() > 64 || request == null
                || request.items() == null || request.items().isEmpty() || request.items().size() > 20) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "批次键和 1 至 20 个有效工单项为必填");
        }
        Set<UUID> ids = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (BatchWorkOrderAssignmentDtos.ItemRequest item : request.items()) {
            if (item.workOrderId() == null || item.version() == null || !item.version().matches("\\d{1,19}")
                    || item.itemIdempotencyKey() == null || item.itemIdempotencyKey().isBlank()
                    || item.itemIdempotencyKey().length() > 64 || item.reason() == null || item.reason().isBlank()
                    || item.reason().length() > 500 || !ids.add(item.workOrderId()) || !keys.add(item.itemIdempotencyKey())) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "批次包含缺失、超长或重复字段");
            }
        }
    }

    private String hashJson(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(value))); }
        catch (Exception ex) { throw new IllegalStateException("无法计算规范请求摘要", ex); }
    }

    private TenantContext requireManager() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) throw new BusinessException("UNAUTHORIZED", HttpStatus.UNAUTHORIZED, "未认证");
        if (!SecurityContextHolder.getContext().getAuthentication()
                .getAuthorities().stream().anyMatch(a -> "ROLE-001".equals(a.getAuthority()))) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅经理可使用批量派单");
        }
        return ctx;
    }

    private BatchAssignmentConflictException conflict(String code, String detail, UUID batchId) {
        return new BatchAssignmentConflictException(code, detail, batchId);
    }

    private BusinessException notFound() { return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "资源不存在"); }
    private boolean hasSqlState(Throwable error, String expected) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && expected.equals(sql.getSQLState())) return true;
        }
        return false;
    }
    private String safeDetail(String code) {
        return switch (code) {
            case "NOT_FOUND" -> "工单不存在或不可见";
            case "VERSION_CONFLICT" -> "工单已变化，请刷新后重试";
            default -> "工单状态或风险不符合批量派单条件";
        };
    }

    private static BatchHeader header(ResultSet rs) throws SQLException {
        return new BatchHeader(rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(),
                rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant());
    }

    public record Registration(UUID batchId, boolean created) { }
    private record BatchHeader(String status, Instant createdAt, Instant completedAt, Instant expiresAt) { }
    record StoredItem(int position, UUID workOrderId, String itemKey, String requestHash, String status,
            String errorCode, String errorDetail) { }

    public static final class BatchAssignmentConflictException extends RuntimeException {
        private final String code;
        private final UUID batchId;

        public BatchAssignmentConflictException(String code, String message, UUID batchId) {
            super(message);
            this.code = code;
            this.batchId = batchId;
        }

        public String getCode() { return code; }
        public UUID getBatchId() { return batchId; }
    }
}
