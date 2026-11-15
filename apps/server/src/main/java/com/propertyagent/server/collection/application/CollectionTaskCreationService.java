package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskDetail;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionIdempotencyRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 人工新建催缴任务（P016-B05-27.c，PAGE-COL-001）。
 *
 * <p>仅 ROLE-003 可对一张已逾期且仍有未缴余额的账单补建催缴任务，作为每日扫描的补充；
 * 任务来源标记 {@link CollectionTask#SOURCE_MANUAL}。创建遵循 STATE-COL-001：
 * 同一账单同阶段只允许一个有效任务（ACTIVE/PAUSED），已有则返回 409；
 * 该房屋存在未关闭服务争议时初始进入 PAUSED(DISPUTE)，否则 ACTIVE。</p>
 *
 * <p>本服务只建任务留档，不发送提醒、不生成草稿、不触发审批；后续节点由每日扫描复用既有流程处理。
 * 与扫描、争议、跳过共用房屋事务锁串行化，并依赖部分唯一索引兜底并发。</p>
 */
@Service
public class CollectionTaskCreationService {

    private static final Logger log = LoggerFactory.getLogger(CollectionTaskCreationService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final CollectionBillingQueryService billingQuery;
    private final CollectionTaskRepository taskRepository;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionUnitLockService unitLocks;
    private final CollectionIdempotencyRepository idempotency;
    private final AuditEventService audit;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public CollectionTaskCreationService(CollectionBillingQueryService billingQuery,
            CollectionTaskRepository taskRepository, ServiceDisputeRepository disputeRepository,
            CollectionUnitLockService unitLocks, CollectionIdempotencyRepository idempotency,
            AuditEventService audit, JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.billingQuery = billingQuery;
        this.taskRepository = taskRepository;
        this.disputeRepository = disputeRepository;
        this.unitLocks = unitLocks;
        this.idempotency = idempotency;
        this.audit = audit;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public CollectionTaskDetail create(UUID billId, String idempotencyKey) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证");
        }
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, ctx.tenantId().toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, ctx.communityId().toString());
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean finance = auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE-003".equals(a.getAuthority()));
        if (!finance) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权创建催缴任务");
        }
        if (billId == null) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "账单 ID 不能为空");
        }

        String key = scopedKey(ctx, idempotencyKey);
        String requestHash = sha256(billId.toString());
        var replay = claimOrReplay(ctx, key, requestHash);
        if (replay != null) {
            return readDetail(replay);
        }

        // 可催缴状态由 billing 端口定义，避免在 collection 重复维护账单状态口径。
        // 正常路径只读一次；仅在被拒时才补查以区分“不存在/跨域”（404）与“状态不可催缴”（409）。
        var bill = billingQuery.findBillForCollection(ctx.tenantId(), billId).orElse(null);
        if (bill == null) {
            if (billingQuery.findBill(ctx.tenantId(), billId).isEmpty()) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账单不存在或不属于当前社区");
            }
            throw new BusinessException("BILL_NOT_COLLECTIBLE", HttpStatus.CONFLICT, "账单当前状态不可催缴");
        }
        LocalDate today = LocalDate.now(SHANGHAI);
        if (bill.unpaidAmount() == null || bill.unpaidAmount().signum() <= 0) {
            throw new BusinessException("BILL_NOT_COLLECTIBLE", HttpStatus.CONFLICT, "账单已无未缴余额，不能创建催缴任务");
        }
        if (bill.dueDate() == null || !bill.dueDate().isBefore(today)) {
            throw new BusinessException("BILL_NOT_COLLECTIBLE", HttpStatus.CONFLICT, "账单尚未逾期，不能创建催缴任务");
        }
        if (bill.ownerAccountId() == null) {
            throw new BusinessException("BILL_NOT_COLLECTIBLE", HttpStatus.CONFLICT, "账单没有主要缴费责任人，不能创建催缴任务");
        }

        unitLocks.lock(ctx.tenantId(), bill.unitId());
        if (taskRepository.findActiveByBillId(ctx.tenantId(), billId).isPresent()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "该账单已存在有效催缴任务");
        }

        Instant now = Instant.now();
        CollectionTask task = new CollectionTask();
        task.setId(UUID.randomUUID());
        task.setTenantId(ctx.tenantId());
        task.setCommunityId(ctx.communityId());
        task.setBillId(billId);
        task.setUnitId(bill.unitId());
        task.setOwnerAccountId(bill.ownerAccountId());
        task.setSource(CollectionTask.SOURCE_MANUAL);
        task.setCurrentStage(0);
        task.setVersion(1L);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        boolean disputed = disputeRepository.findOpenByUnitId(ctx.tenantId(), bill.unitId()).isPresent();
        if (disputed) {
            task.setStatus(CollectionTask.STATUS_PAUSED);
            task.setPausedReason("DISPUTE");
            task.setPausedAt(now);
        } else {
            task.setStatus(CollectionTask.STATUS_ACTIVE);
        }
        try {
            taskRepository.insert(task);
        } catch (DuplicateKeyException ex) {
            // 部分唯一索引 uq_collection_task_active 兜底并发扫描/创建
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "该账单已存在有效催缴任务");
        }

        audit.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), Instant.now(),
                AuditEventService.DOMAIN_COLLECTION, AuditEventService.ACTOR_STAFF, ctx.operatorId(), "财务人员",
                null, "COLLECTION_TASK_CREATED", "L2", "collectionTask", task.getId(),
                null, task.getStatus(), AuditEventService.RESULT_SUCCESS, "财务人工创建催缴任务", null,
                Map.of("billId", billId.toString(), "source", CollectionTask.SOURCE_MANUAL)));
        log.info("collection_task_created_manually tenantId={} taskId={} billId={} status={} operatorId={}",
                ctx.tenantId(), task.getId(), billId, task.getStatus(), ctx.operatorId());

        CollectionTaskDetail detail = new CollectionTaskDetail(
                task.getId(), task.getBillId(), bill.billNo(),
                task.getUnitId(), null,
                task.getOwnerAccountId(), null,
                task.getStatus(), task.getSource(), task.getPausedReason(), task.getCurrentStage(),
                task.getNextActionAt(), task.getCreatedAt(), task.getVersion(),
                List.of(), List.of(), List.of(), null, null, null, null);
        idempotency.complete(ctx.tenantId(), key, writeDetail(detail));
        return detail;
    }

    private String claimOrReplay(TenantContext ctx, String key, String requestHash) {
        if (idempotency.tryClaim(ctx.tenantId(), key, requestHash, Instant.now())) return null;
        var row = idempotency.find(ctx.tenantId(), key)
                .orElseThrow(() -> conflict("TASK_IN_PROGRESS", "请求正在处理中"));
        if (!row.requestHash().equals(requestHash)) {
            throw conflict("IDEMPOTENCY_CONFLICT", "相同幂等键对应了不同请求");
        }
        if (!"COMPLETED".equals(row.status()) || row.response() == null) {
            throw conflict("TASK_IN_PROGRESS", "请求正在处理中");
        }
        return row.response();
    }

    private String scopedKey(TenantContext ctx, String value) {
        if (value == null || value.isBlank() || value.length() > 64) {
            throw new BusinessException("INVALID_IDEMPOTENCY_KEY", HttpStatus.BAD_REQUEST,
                    "Idempotency-Key 必填且不超过 64 字符");
        }
        return "createCollectionTask:" + sha256(ctx.operatorId() + ":" + value.trim());
    }

    private CollectionTaskDetail readDetail(String json) {
        try {
            return objectMapper.readValue(json, CollectionTaskDetail.class);
        } catch (Exception ex) {
            throw new IllegalStateException("催缴任务幂等响应反序列化失败", ex);
        }
    }

    private String writeDetail(CollectionTaskDetail detail) {
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (Exception ex) {
            throw new IllegalStateException("催缴任务幂等响应序列化失败", ex);
        }
    }

    private static BusinessException conflict(String code, String message) {
        return new BusinessException(code, HttpStatus.CONFLICT, message);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
