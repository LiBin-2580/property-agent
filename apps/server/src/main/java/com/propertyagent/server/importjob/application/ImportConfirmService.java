package com.propertyagent.server.importjob.application;

import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.importjob.domain.IdempotencyRecord;
import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.dto.ImportBatchResponse;
import com.propertyagent.server.importjob.dto.ImportBatchResponseAssembler;
import com.propertyagent.server.importjob.repository.IdempotencyRepository;
import com.propertyagent.server.importjob.repository.ImportJobRepository;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountWriteService;
import com.propertyagent.server.property.api.PropertyLedgerImportService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 导入确认服务（P003-M2-3 假设 5/7，FR-ADM-008、AC-001）。
 *
 * <p>confirmImport 为<strong>同步事务</strong>（契约 200 非 202，不走任务表）：
 * 幂等键三态（重放返回首次结果 + Idempotency-Replayed / 同 Key 不同载荷
 * 409 IDEMPOTENCY_CONFLICT / 处理中 409 TASK_IN_PROGRESS）；
 * 单事务按外键顺序整批写入（building → property_unit → owner_contact →
 * owner_account（经 identity.api）→ owner_contact_unit → property_owner_binding）；
 * 写入失败整体回滚并置批次 FAILED（终态，无部分数据，用户重新上传）。
 *
 * <p>事务说明（P003-M2-3 发现 10）：{@code doConfirm} 的 {@code @Transactional}
 * 因同 class 自调用不生效，实际事务边界在调用方
 * {@code ImportApplicationService.confirm}（入口开事务，RLS 注入与原子性由此保证）；
 * 失败置 FAILED 在独立 bean {@code ImportBatchStateService}（REQUIRES_NEW 独立事务，
 * 避免自调用使代理失效、FAILED 随外层回滚丢失）。</p>
 */
@Service
public class ImportConfirmService {

    private static final Logger log = LoggerFactory.getLogger(ImportConfirmService.class);

    /** 幂等键有效期（假设 5：默认 24 小时，与审批过期对齐）。 */
    private static final java.time.Duration IDEMPOTENCY_TTL = java.time.Duration.ofHours(24);

    /** 置 FAILED 前重试标记的批次数（防御：只处理存在且非终态的批次）。 */
    private static final Set<String> STATE_CONFLICT_CODES = Set.of(
            "STATE_CONFLICT", "VERSION_CONFLICT", "IDEMPOTENCY_CONFLICT",
            "TASK_IN_PROGRESS", "NOT_FOUND");

    private final ImportJobRepository importJobRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final ImportValidationService validationService;
    private final PropertyLedgerImportService ledgerImportService;
    private final OwnerAccountWriteService ownerAccountWriteService;
    private final ImportFileService importFileService;
    private final TaskQueryService taskQueryService;
    private final ObjectMapper objectMapper;
    private final ImportBatchStateService batchStateService;

    public ImportConfirmService(ImportJobRepository importJobRepository,
                                IdempotencyRepository idempotencyRepository,
                                ImportValidationService validationService,
                                PropertyLedgerImportService ledgerImportService,
                                OwnerAccountWriteService ownerAccountWriteService,
                                ImportFileService importFileService,
                                TaskQueryService taskQueryService,
                                ObjectMapper objectMapper,
                                ImportBatchStateService batchStateService) {
        this.importJobRepository = importJobRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.validationService = validationService;
        this.ledgerImportService = ledgerImportService;
        this.ownerAccountWriteService = ownerAccountWriteService;
        this.importFileService = importFileService;
        this.taskQueryService = taskQueryService;
        this.objectMapper = objectMapper;
        this.batchStateService = batchStateService;
    }

    /** 确认结果（response 为序列化后的 ImportBatchResponse 快照；replayed 供响应头）。 */
    public record ConfirmResult(String responseJson, boolean replayed) {
    }

    /** 幂等入口（非事务）：快路径重放 + 状态冲突不置 FAILED，其余异常置 FAILED。 */
    public ConfirmResult confirm(UUID batchId, String idempotencyKey,
                                 Long expectedVersion, InputStream excelStream) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        idempotencyRepository.deleteExpired(Instant.now());

        String requestHash = hash(batchId, expectedVersion);
        IdempotencyRecord existing = idempotencyRepository.findByKey(ctx.tenantId(), idempotencyKey)
                .orElse(null);
        if (existing != null) {
            return handleExisting(ctx.tenantId(), existing, requestHash);
        }
        try {
            return doConfirm(ctx, batchId, idempotencyKey, requestHash, expectedVersion, excelStream);
        } catch (BusinessException ex) {
            if (STATE_CONFLICT_CODES.contains(ex.getCode())) {
                throw ex;
            }
            batchStateService.markFailed(batchId);
            throw ex;
        } catch (RuntimeException ex) {
            batchStateService.markFailed(batchId);
            throw ex;
        }
    }

    private ConfirmResult handleExisting(UUID tenantId, IdempotencyRecord existing, String requestHash) {
        if (IdempotencyRecord.STATUS_COMPLETED.equals(existing.getStatus())) {
            if (requestHash.equals(existing.getRequestHash())) {
                log.info("幂等重放 key={} tenantId={}", existing.getKey(), tenantId);
                return new ConfirmResult(existing.getResponse(), true);
            }
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                    "同一幂等键已用于不同请求，禁止重放不同载荷");
        }
        throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT,
                "该确认请求正在处理中，请稍后查询批次状态");
    }

    /** 单事务整批写入（P003-M2-3 步骤 6 写入顺序）。 */
    @Transactional
    public ConfirmResult doConfirm(TenantContext ctx, UUID batchId, String idempotencyKey,
                                   String requestHash, Long expectedVersion, InputStream excelStream) {
        // 幂等抢占（并发首次请求只有一个成功；失败者在下方重查判定）
        boolean acquired = idempotencyRepository.tryInsertRunning(ctx.tenantId(), idempotencyKey,
                requestHash, Instant.now(), Instant.now().plus(IDEMPOTENCY_TTL));
        if (!acquired) {
            IdempotencyRecord record = idempotencyRepository.findByKey(ctx.tenantId(), idempotencyKey)
                    .orElseThrow(() -> new BusinessException("TASK_IN_PROGRESS",
                            HttpStatus.CONFLICT, "该确认请求正在处理中"));
            return handleExisting(ctx.tenantId(), record, requestHash);
        }

        ImportBatch batch = importJobRepository.findBatchById(ctx.tenantId(), batchId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在"));
        if (!ImportBatch.STATUS_READY.equals(batch.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "仅 READY 状态可确认，当前：" + batch.getStatus());
        }
        if (expectedVersion != null && !expectedVersion.equals(batch.getVersion())) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                    "批次已被修改，请刷新后重试");
        }

        // 确认事务内重解析 + 校验（保证写入数据与最新校验一致；防御：不应有错误）
        ImportValidationService.ParseOutcome outcome = validationService.parseAndValidate(
                ctx.tenantId(), excelStream);
        if (!outcome.errors().isEmpty()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "批次数据存在校验错误，请修正后重新校验");
        }

        // 整批写入（外键顺序；同一手机号多行 = 同一账号多房屋，只创建一个账号）
        int created = 0;
        int updated = 0;
        Map<String, UUID> buildingCache = new HashMap<>();
        Map<String, PropertyLedgerImportService.WriteResult> unitCache = new HashMap<>();
        Map<String, UUID> contactCache = new HashMap<>();
        Map<String, UUID> accountCache = new HashMap<>();
        for (ImportValidationService.ValidatedRow row : outcome.rows()) {
            UUID buildingId = buildingCache.computeIfAbsent(row.buildingName(),
                    n -> ledgerImportService.upsertBuildingByName(ctx.tenantId(), ctx.communityId(),
                            n, row.buildingCode(), ctx.operatorId()).id());
            // summary 按实际 upsert 结果统计（created/updated，契约 ImportBatchSummary）
            PropertyLedgerImportService.WriteResult unitResult = unitCache.computeIfAbsent(
                    row.unitNo(), n -> ledgerImportService.upsertUnit(
                            ctx.tenantId(), ctx.communityId(), buildingId,
                            n, row.area(), row.remark(), ctx.operatorId()));
            if (unitResult.created()) {
                created++;
            } else {
                updated++;
            }
            UUID unitId = unitResult.id();
            UUID contactId = contactCache.computeIfAbsent(row.phone(),
                    p -> ledgerImportService.upsertContactByPhone(ctx.tenantId(), ctx.communityId(),
                            row.contactName(), p, ctx.operatorId()).id());
            UUID accountId = accountCache.computeIfAbsent(row.phone(),
                    p -> {
                        OwnerAccountBrief existingAccount = ownerAccountWriteService
                                .findByPhone(ctx.tenantId(), p).orElse(null);
                        if (existingAccount != null) {
                            return existingAccount.accountId();
                        }
                        return ownerAccountWriteService.createWithPlaceholderPassword(
                                ctx.tenantId(), ctx.communityId(), contactId, p, ctx.operatorId())
                                .accountId();
                    });
            ledgerImportService.linkContactUnit(ctx.tenantId(), ctx.communityId(), contactId, unitId,
                    ctx.operatorId());
            ledgerImportService.upsertBinding(ctx.tenantId(), ctx.communityId(), unitId, accountId,
                    row.primaryPayer(), ctx.operatorId());
        }

        String summary = "{\"created\":" + created + ",\"updated\":" + updated
                + ",\"conflicts\":0}";
        batch.setStatus(ImportBatch.STATUS_CONFIRMED);
        batch.setConfirmedAt(Instant.now());
        batch.setSummary(summary);
        int rows = importJobRepository.updateBatch(batch);
        if (rows == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                    "批次已被并发修改，请刷新后重试");
        }
        log.info("确认完成 batchId={} rows={} operatorId={}", batchId, outcome.rows().size(),
                ctx.operatorId());

        UUID taskId = taskQueryService.findLatestByBusinessKey(ctx.tenantId(), batchId.toString())
                .map(TaskQueryService.TaskBrief::taskId).orElse(null);
        ImportBatchResponse response = ImportBatchResponseAssembler.from(batch, taskId);
        String responseJson = toJson(response);
        idempotencyRepository.complete(ctx.tenantId(), idempotencyKey, responseJson, Instant.now());
        return new ConfirmResult(responseJson, false);
    }

    // ---------- 私有辅助 ----------

    /** 请求载荷哈希：batchId + 期望版本（同 Key 同载荷判定，System Design §9.1）。 */
    private static String hash(UUID batchId, Long expectedVersion) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String payload = batchId + "|" + (expectedVersion == null ? "" : expectedVersion);
            byte[] bytes = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private String toJson(ImportBatchResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化确认结果失败", ex);
        }
    }
}