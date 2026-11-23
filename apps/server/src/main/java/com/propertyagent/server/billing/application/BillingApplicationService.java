package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.domain.Bill;
import com.propertyagent.server.billing.dto.BillingDtos;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.billing.repository.BillingRepository.AdjustmentRow;
import com.propertyagent.server.billing.repository.BillingRepository.AllocationRow;
import com.propertyagent.server.billing.repository.BillingRepository.BillAmountUpdate;
import com.propertyagent.server.billing.repository.BillingRepository.BillNumberAssignment;
import com.propertyagent.server.billing.repository.BillingRepository.ChargeStandardRow;
import com.propertyagent.server.billing.repository.BillingRepository.PaymentRow;
import com.propertyagent.server.billing.repository.BillingRepository.PreviewRow;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.property.api.BillingPropertyQueryService.OwnerUnitAccess;
import com.propertyagent.server.property.api.BillingPropertyQueryService.UnitBillingBrief;
import com.propertyagent.server.billing.api.BillCancelledEvent;
import com.propertyagent.server.billing.api.BillPaidEvent;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** M6 收费标准、账单、缴费与业主账单应用服务。 */
@Service
public class BillingApplicationService {

    private static final Logger log = LoggerFactory.getLogger(BillingApplicationService.class);
    private static final Set<String> FEE_TYPES = Set.of("PROPERTY_FEE", "PARKING_FEE");
    private static final Set<String> BILLING_PERIODS = Set.of("MONTH", "QUARTER", "YEAR");
    private static final Set<String> STANDARD_STATUSES = Set.of("ACTIVE", "DISABLED");
    private static final Set<String> BILL_STATUSES = Set.of(
            "DRAFT_PREVIEW", "CONFIRMED_UNPAID", "PARTIALLY_PAID", "PAID", "CANCELLED");
    private static final Set<String> PAYMENT_METHODS = Set.of(
            "CASH", "BANK_TRANSFER", "WECHAT", "ALIPAY", "OTHER");
    private static final Set<String> ADJUSTMENT_TYPES = Set.of("REVERSAL", "CORRECTION");

    private final BillingRepository repository;
    private final BillingPropertyQueryService propertyQueryService;
    private final InternalAccountQueryService internalAccountQueryService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditEventService auditEventService;
    private final BillingImportBatchStateService importBatchStateService;

    public BillingApplicationService(BillingRepository repository,
                                     BillingPropertyQueryService propertyQueryService,
                                     InternalAccountQueryService internalAccountQueryService,
                                     ObjectMapper objectMapper,
                                     ApplicationEventPublisher eventPublisher,
                                     AuditEventService auditEventService,
                                     BillingImportBatchStateService importBatchStateService) {
        this.repository = repository;
        this.propertyQueryService = propertyQueryService;
        this.internalAccountQueryService = internalAccountQueryService;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.auditEventService = auditEventService;
        this.importBatchStateService = importBatchStateService;
    }

    @Transactional
    public BillingDtos.ChargeStandardResponse createChargeStandard(
            BillingDtos.ChargeStandardCreateRequest request) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        validateFeeType(request.feeType());
        validateBillingPeriod(request.billingPeriod());
        validateDates(request.effectiveFrom(), request.effectiveTo());
        Instant now = Instant.now();
        ChargeStandardRow row = new ChargeStandardRow(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                request.name().trim(), request.feeType(), money(request.unitPrice()), request.billingPeriod(),
                request.effectiveFrom(), request.effectiveTo(), "ACTIVE", 0L,
                ctx.operatorId(), now, ctx.operatorId(), now);
        try {
            repository.insertChargeStandard(row);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // uq_charge_standard_current_name_fee：同名同费型仅一行现行标准
            throw conflict("STATE_CONFLICT", "已存在同名称同费用类型的现行收费标准");
        }
        return standardResponse(row);
    }

    @Transactional
    public BillingDtos.ChargeStandardResponse updateChargeStandard(
            UUID standardId, BillingDtos.ChargeStandardUpdateRequest request, String ifMatch) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        validateBillingPeriod(request.billingPeriod());
        ChargeStandardRow current = standard(ctx, standardId, "update");
        long version = parseVersion(ifMatch);
        if (current.version() != version) {
            throw conflict("VERSION_CONFLICT", "收费标准已被其他操作更新");
        }
        validateDates(current.effectiveFrom(), request.effectiveTo());
        ChargeStandardRow updated = new ChargeStandardRow(current.id(), current.tenantId(), current.communityId(),
                request.name().trim(), current.feeType(), money(request.unitPrice()), request.billingPeriod(),
                current.effectiveFrom(), request.effectiveTo(), current.status(), version,
                current.createdBy(), current.createdAt(), ctx.operatorId(), Instant.now());
        if (repository.updateChargeStandard(updated) != 1) {
            throw conflict("VERSION_CONFLICT", "收费标准已被其他操作更新");
        }
        return standardResponse(repository.findChargeStandard(ctx.tenantId(), standardId).orElseThrow());
    }

    @Transactional
    public BillingDtos.ChargeStandardResponse disableChargeStandard(UUID standardId, String ifMatch) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        ChargeStandardRow current = standard(ctx, standardId, "disable");
        long version = parseVersion(ifMatch);
        if (current.version() != version) {
            throw conflict("VERSION_CONFLICT", "收费标准已被其他操作更新");
        }
        if ("DISABLED".equals(current.status())) {
            return standardResponse(current);
        }
        ChargeStandardRow disabled = new ChargeStandardRow(current.id(), current.tenantId(), current.communityId(),
                current.name(), current.feeType(), current.unitPrice(), current.billingPeriod(),
                current.effectiveFrom(), current.effectiveTo(), "DISABLED", version,
                current.createdBy(), current.createdAt(), ctx.operatorId(), Instant.now());
        if (repository.updateChargeStandard(disabled) != 1) {
            throw conflict("VERSION_CONFLICT", "收费标准已被其他操作更新");
        }
        return standardResponse(repository.findChargeStandard(ctx.tenantId(), standardId).orElseThrow());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BillingDtos.ChargeStandardPage listChargeStandards(String keyword, String feeType, String status,
                                                               long offset, int limit) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        if (keyword != null && keyword.length() > 64) {
            throw bad("INVALID_KEYWORD", "收费标准名称关键词最多 64 个字符");
        }
        String normalizedKeyword = keyword == null ? null
                : keyword.replaceAll("^[\\s\\p{Z}\\uFEFF]+|[\\s\\p{Z}\\uFEFF]+$", "");
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) normalizedKeyword = null;
        if (feeType != null) validateFeeType(feeType);
        if (status != null && !STANDARD_STATUSES.contains(status)) {
            throw bad("INVALID_STATUS", "收费标准状态无效");
        }
        return new BillingDtos.ChargeStandardPage(offset, limit,
                repository.countChargeStandards(ctx.tenantId(), ctx.communityId(), normalizedKeyword, feeType, status),
                repository.listChargeStandards(ctx.tenantId(), ctx.communityId(), normalizedKeyword,
                        feeType, status, offset, limit)
                        .stream().map(this::standardResponse).toList());
    }

    // ===== 31 收费标准批量导入（FR-BILL-016，STATE-BILL-IMP-001）=====

    /**
     * 上传 CSV 并同步完成全量校验，创建导入批次（READY/INVALID）。上传不写入 charge_standard。
     */
    @Transactional
    public BillingDtos.ChargeStandardImportBatchResponse importChargeStandards(MultipartFile file) {
        TenantContext ctx = context();
        requireFinancialRole();
        repository.activateContext(ctx);
        if (file == null || file.isEmpty()) {
            throw bad("INVALID_FILE", "上传文件为空");
        }
        if (file.getSize() > ChargeStandardImportParser.MAX_FILE_BYTES) {
            throw new BusinessException("FILE_TOO_LARGE", HttpStatus.PAYLOAD_TOO_LARGE,
                    "文件超过 2 MiB 上限");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (java.io.IOException ex) {
            log.warn("charge standard import file read failed operatorId={}", ctx.operatorId(), ex);
            throw bad("INVALID_FILE", "文件读取失败");
        }
        Set<String> existingKeys = repository.listActiveStandardKeys(ctx.tenantId(), ctx.communityId());
        ChargeStandardImportParser.ParseResult parsed;
        try {
            parsed = ChargeStandardImportParser.parse(bytes, existingKeys);
        } catch (ChargeStandardImportParser.InvalidHeaderException ex) {
            throw bad("INVALID_TEMPLATE", ex.getMessage());
        } catch (ChargeStandardImportParser.RowLimitExceededException ex) {
            throw bad("INVALID_ROW_LIMIT", ex.getMessage());
        } catch (IllegalArgumentException ex) {
            throw bad("INVALID_FILE", "文件内容无法解析为有效 CSV（需 UTF-8 且含表头）");
        }
        if (parsed.totalRows() == 0) {
            throw bad("INVALID_TEMPLATE", "文件未包含任何数据行");
        }
        String status = parsed.errors().isEmpty() ? "READY" : "INVALID";
        long invalidRowCount = parsed.errors().stream().map(
                ChargeStandardImportParser.RowError::rowNo).distinct().count();
        Instant now = Instant.now();
        BillingRepository.ImportBatchRow batch = new BillingRepository.ImportBatchRow(
                UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), sanitizeFileName(file.getOriginalFilename()),
                status, parsed.totalRows(), parsed.rows().size(), (int) invalidRowCount,
                json(importRowDtos(parsed.rows())), json(importErrorDtos(parsed.errors())),
                null, ctx.operatorId(), now, null, 0L);
        repository.insertImportBatch(batch);
        return importBatchResponse(batch);
    }

    /** 查询导入批次报告（含校验通过行与错误明细）。 */
    @Transactional(readOnly = true)
    public BillingDtos.ChargeStandardImportBatchResponse getChargeStandardImportBatch(UUID batchId) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        BillingRepository.ImportBatchRow batch = repository.findImportBatch(ctx.tenantId(), batchId)
                .orElseThrow(() -> notFound(ctx, "charge_standard_import_batch", batchId, "get", "导入批次不存在"));
        return importBatchResponse(batch);
    }

    /**
     * 确认导入批次：REPEATABLE_READ 快照内复核冲突后整批原子写入 charge_standard，
     * 批次状态更新与审计同事务提交；任一行失败全批回滚并置 FAILED。
     */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public BillingDtos.ChargeStandardImportBatchResponse confirmChargeStandardImport(
            UUID batchId, String idempotencyKey, String ifMatch) {
        TenantContext ctx = context();
        requireFinancialRole();
        repository.activateContext(ctx);
        String scopedIdempotencyKey = scopedKey(ctx, "charge-standard-import", idempotencyKey);
        String normalizedIfMatch = ifMatch == null || ifMatch.isBlank()
                ? "" : String.valueOf(parseVersion(ifMatch));
        String requestHash = hash(batchId + ":" + normalizedIfMatch);
        String replay = claimOrReplay(ctx, scopedIdempotencyKey, requestHash);
        if (replay != null) {
            return read(replay, BillingDtos.ChargeStandardImportBatchResponse.class);
        }
        BillingRepository.ImportBatchRow batch = repository.findImportBatch(ctx.tenantId(), batchId)
                .orElseThrow(() -> notFound(ctx, "charge_standard_import_batch", batchId, "confirm", "导入批次不存在"));
        if (ifMatch != null && !ifMatch.isBlank()) {
            long version = parseVersion(ifMatch);
            if (batch.version() != version) {
                throw conflict("VERSION_CONFLICT", "导入批次已被其他操作更新");
            }
        }
        if (!"READY".equals(batch.status())) {
            throw bad("BATCH_NOT_READY", switch (batch.status()) {
                case "INVALID" -> "批次校验未通过，不能确认";
                case "CONFIRMED" -> "批次已确认，无需重复确认";
                default -> "批次写入失败，不可重试，请重新上传";
            });
        }
        List<ChargeStandardImportParser.ParsedRow> rows = readImportRows(batch.rowsJson());
        Set<String> existingKeys = repository.listActiveStandardKeys(ctx.tenantId(), ctx.communityId());
        for (ChargeStandardImportParser.ParsedRow row : rows) {
            if (existingKeys.contains(row.conflictKey())) {
                throw conflict("CHARGE_STANDARD_CONFLICT",
                        "存在同名称同费用类型的 ACTIVE 收费标准，导入被拒绝；请重新上传或走调整申请流程");
            }
        }
        Instant now = Instant.now();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fileName", batch.fileName());
        summary.put("createdRows", rows.size());
        String summaryJson = json(summary);
        // 审计先行提交于同一事务：审计失败时批次行锁尚未持有，markFailed(REQUIRES_NEW) 不会自死锁
        try {
            auditEventService.append(importAuditEvent(ctx, batch, rows.size()));
            for (ChargeStandardImportParser.ParsedRow row : rows) {
                repository.insertChargeStandard(new ChargeStandardRow(UUID.randomUUID(), ctx.tenantId(),
                        ctx.communityId(), row.name(), row.feeType(), row.unitPrice(), row.billingPeriod(),
                        row.effectiveFrom(), row.effectiveTo(), "ACTIVE", 0L,
                        ctx.operatorId(), now, ctx.operatorId(), now));
            }
            if (repository.confirmImportBatch(ctx.tenantId(), batchId, batch.version(), summaryJson, now) != 1) {
                throw conflict("VERSION_CONFLICT", "导入批次已被其他操作更新");
            }
        } catch (BusinessException ex) {
            // 业务冲突（如并发版本）：事务回滚，批次保持 READY 供重新确认
            throw ex;
        } catch (RuntimeException ex) {
            // 写入失败：整批回滚，独立事务落 FAILED，不留部分数据
            importBatchStateService.markFailed(ctx, batchId);
            throw ex;
        }
        BillingRepository.ImportBatchRow confirmed = new BillingRepository.ImportBatchRow(
                batch.id(), batch.tenantId(), batch.communityId(), batch.fileName(), "CONFIRMED",
                batch.totalRows(), batch.validRows(), batch.errorCount(), batch.rowsJson(),
                batch.errorsJson(), summaryJson, batch.createdBy(), batch.createdAt(), now,
                batch.version() + 1);
        BillingDtos.ChargeStandardImportBatchResponse response = importBatchResponse(confirmed);
        repository.completeIdempotency(ctx.tenantId(), scopedIdempotencyKey, json(response));
        return response;
    }

    private OperationsEvent importAuditEvent(TenantContext ctx, BillingRepository.ImportBatchRow batch,
                                             int createdRows) {
        Map<String, Object> auditContext = new LinkedHashMap<>();
        auditContext.put("fileName", batch.fileName());
        auditContext.put("createdRows", createdRows);
        auditContext.put("batchStatus", "CONFIRMED");
        return new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), Instant.now(),
                AuditEvent.DOMAIN_BILLING, AuditEventService.ACTOR_STAFF, ctx.operatorId(), null, null,
                "CHARGE_STANDARDS_IMPORTED", null, "charge_standard_import_batch", batch.id(),
                "READY", "CONFIRMED", AuditEvent.RESULT_SUCCESS, null, null, auditContext);
    }

    private static void requireFinancialRole() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Set<String> roles = authentication == null ? Set.of() : authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        if (!roles.contains("ROLE-003")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "仅 ROLE-003 可执行收费标准导入操作");
        }
    }

    private static String sanitizeFileName(String original) {
        String value = original == null || original.isBlank() ? "charge-standards.csv" : original.trim();
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        return value.length() > 255 ? value.substring(value.length() - 255) : value;
    }

    private List<BillingDtos.ChargeStandardImportRow> importRowDtos(
            List<ChargeStandardImportParser.ParsedRow> rows) {
        return rows.stream().map(row -> new BillingDtos.ChargeStandardImportRow(row.rowNo(), row.name(),
                row.feeType(), row.billingPeriod(), row.unitPrice().toPlainString(),
                row.effectiveFrom(), row.effectiveTo())).toList();
    }

    private List<BillingDtos.ChargeStandardImportErrorItem> importErrorDtos(
            List<ChargeStandardImportParser.RowError> errors) {
        return errors.stream().map(error -> new BillingDtos.ChargeStandardImportErrorItem(error.rowNo(),
                error.field(), error.errorCode(), error.message(), error.suggestion())).toList();
    }

    private List<ChargeStandardImportParser.ParsedRow> readImportRows(String rowsJson) {
        try {
            BillingDtos.ChargeStandardImportRow[] items = objectMapper.readValue(rowsJson,
                    BillingDtos.ChargeStandardImportRow[].class);
            return List.of(items).stream().map(row -> new ChargeStandardImportParser.ParsedRow(row.rowNo(),
                    row.name(), row.feeType(), row.billingPeriod(), new BigDecimal(row.unitPrice()),
                    row.effectiveFrom(), row.effectiveTo())).toList();
        } catch (Exception ex) {
            throw new IllegalStateException("导入批次行数据反序列化失败", ex);
        }
    }

    private BillingDtos.ChargeStandardImportBatchResponse importBatchResponse(BillingRepository.ImportBatchRow batch) {
        List<BillingDtos.ChargeStandardImportRow> rows;
        List<BillingDtos.ChargeStandardImportErrorItem> errors;
        try {
            rows = List.of(objectMapper.readValue(batch.rowsJson(), BillingDtos.ChargeStandardImportRow[].class));
            errors = List.of(objectMapper.readValue(batch.errorsJson(),
                    BillingDtos.ChargeStandardImportErrorItem[].class));
        } catch (Exception ex) {
            throw new IllegalStateException("导入批次报告反序列化失败", ex);
        }
        return new BillingDtos.ChargeStandardImportBatchResponse(batch.id(), batch.fileName(), batch.status(),
                batch.totalRows(), batch.validRows(), batch.errorCount(), rows, errors,
                String.valueOf(batch.version()), batch.createdAt(), batch.confirmedAt());
    }

    @Transactional
    public BillingDtos.BillPreviewResponse previewBills(BillingDtos.BillPreviewRequest request) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        validateFeeType(request.feeType());
        if (request.periodEnd().isBefore(request.periodStart())) {
            throw bad("INVALID_PERIOD", "计费结束日期不得早于开始日期");
        }
        List<UnitBillingBrief> units = propertyQueryService.listUnits(ctx.tenantId(), request.unitIds());
        if (request.unitIds() != null && !request.unitIds().isEmpty()
                && units.size() != new LinkedHashSet<>(request.unitIds()).size()) {
            Set<UUID> foundIds = units.stream().map(UnitBillingBrief::unitId).collect(Collectors.toSet());
            UUID missingUnit = request.unitIds().stream().filter(id -> !foundIds.contains(id)).findFirst().orElse(null);
            throw notFound(ctx, "bill_preview", missingUnit, "preview", "房屋不存在");
        }
        OptionalStandard standard = new OptionalStandard(repository.findApplicableStandard(
                ctx.tenantId(), request.feeType(), request.periodStart(), request.periodEnd()).orElse(null));
        List<BillingDtos.BillPreviewItem> items = new ArrayList<>();
        List<Bill> draftBills = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        UUID previewId = UUID.randomUUID();
        Instant now = Instant.now();
        for (UnitBillingBrief unit : units) {
            BillingDtos.BillPreviewItem item = previewItem(ctx, request, unit, standard.value());
            items.add(item);
            if (item.ok()) {
                BigDecimal amount = new BigDecimal(item.amount());
                total = total.add(amount);
                Bill draft = new Bill();
                draft.setId(UUID.randomUUID()); draft.setTenantId(ctx.tenantId());
                draft.setCommunityId(ctx.communityId()); draft.setUnitId(unit.unitId());
                draft.setFeeType(request.feeType()); draft.setAmount(amount);
                draft.setPaidAmount(BigDecimal.ZERO.setScale(2)); draft.setUnpaidAmount(amount);
                draft.setPeriodStart(request.periodStart()); draft.setPeriodEnd(request.periodEnd());
                draft.setDueDate(request.periodEnd().plusDays(15)); draft.setStatus(Bill.STATUS_DRAFT_PREVIEW);
                draft.setBasis(item.basis()); draft.setPreviewId(previewId); draft.setCreatedAt(now); draft.setUpdatedAt(now);
                draftBills.add(draft);
            }
        }
        int errors = (int) items.stream().filter(item -> !item.ok()).count();
        BillingDtos.BillPreviewSummary summary = new BillingDtos.BillPreviewSummary(items.size(), formatMoney(total));
        Instant expiresAt = now.plusSeconds(1800);
        repository.insertPreview(new PreviewRow(previewId, ctx.tenantId(), ctx.communityId(), request.feeType(),
                request.periodStart(), request.periodEnd(), json(request.unitIds()), json(items), errors,
                json(summary), expiresAt, "ACTIVE", ctx.operatorId(), now));
        if (!draftBills.isEmpty()) {
            repository.insertDraftBills(draftBills);
        }
        return new BillingDtos.BillPreviewResponse(previewId, items, errors, summary, expiresAt);
    }

    @Transactional
    public List<BillingDtos.BillResponse> generateBills(BillingDtos.BillGenerateRequest request,
                                                        String idempotencyKey) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        String key = scopedKey(ctx, "generateBills", idempotencyKey);
        String hash = hash(json(request));
        var replay = claimOrReplay(ctx, key, hash);
        if (replay != null) {
            return List.of(read(replay, BillingDtos.BillResponse[].class));
        }
        PreviewRow preview = repository.findPreviewForUpdate(ctx.tenantId(), request.previewId())
                .orElseThrow(() -> notFound(ctx, "bill_preview", request.previewId(), "generate", "账单预览不存在"));
        Instant now = Instant.now();
        if (preview.expiresAt().isBefore(now)) {
            repository.expirePreview(ctx.tenantId(), preview.id(), ctx.communityId());
            throw conflict("PREVIEW_EXPIRED", "账单预览已过期，请重新预览");
        }
        if (!"ACTIVE".equals(preview.status()) || preview.errorCount() > 0) {
            throw conflict("BILL_GENERATION_CONFLICT", "预览已确认或包含异常项");
        }
        List<Bill> drafts = repository.findBillsByPreviewForUpdate(ctx.tenantId(), preview.id());
        if (drafts.isEmpty()) {
            throw conflict("BILL_GENERATION_CONFLICT", "预览没有可确认账单");
        }
        List<Long> sequences = repository.nextBillSequences(drafts.size());
        List<BillNumberAssignment> assignments = new ArrayList<>(drafts.size());
        for (int index = 0; index < drafts.size(); index++) {
            Bill bill = drafts.get(index);
            String no = "BILL-" + now.atZone(ZoneOffset.UTC).toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)
                    + "-" + String.format("%06d", sequences.get(index));
            assignments.add(new BillNumberAssignment(bill.getId(), no));
        }
        try {
            if (Arrays.stream(repository.confirmDraftBills(ctx.tenantId(), assignments, now)).anyMatch(count -> count != 1)) {
                throw conflict("BILL_GENERATION_CONFLICT", "账单状态已变化");
            }
        } catch (DataIntegrityViolationException ex) {
            throw conflict("BILL_GENERATION_CONFLICT", "同房屋、费用类型和账期已存在有效账单");
        }
        // uk_bill_active_period 部分唯一索引已保证同一 unit/fee_type/period 只有一张有效账单，
        // 并发生成时 DataIntegrityViolationException 会捕获冲突，无需额外逐单检查（消除 N+1）。
        repository.consumePreview(ctx.tenantId(), preview.id());
        List<Bill> confirmed = repository.findBills(ctx.tenantId(), drafts.stream().map(Bill::getId).toList());
        Map<UUID, UnitBillingBrief> units = unitMap(ctx, confirmed.stream().map(Bill::getUnitId).toList());
        List<BillingDtos.BillResponse> response = confirmed.stream().map(b -> billResponse(b, units.get(b.getUnitId()))).toList();
        repository.completeIdempotency(ctx.tenantId(), key, json(response));
        return response;
    }

    @Transactional(readOnly = true)
    public BillingDtos.BillPage listBills(String feeType, String status, UUID unitId,
                                           LocalDate periodStart, LocalDate periodEnd,
                                           long offset, int limit) {
        TenantContext ctx = staffBillingReadContext();
        if (feeType != null) validateFeeType(feeType);
        if (status != null) validateBillStatus(status);
        List<Bill> bills = repository.listBills(ctx.tenantId(), feeType, status, unitId,
                periodStart, periodEnd, offset, limit);
        Map<UUID, UnitBillingBrief> units = unitMap(ctx, bills.stream().map(Bill::getUnitId).toList());
        return new BillingDtos.BillPage(offset, limit,
                repository.countBills(ctx.tenantId(), feeType, status, unitId, periodStart, periodEnd),
                bills.stream().map(b -> billResponse(b, units.get(b.getUnitId()))).toList());
    }

    @Transactional(readOnly = true)
    public BillingDtos.BillDetailResponse getBill(UUID billId) {
        TenantContext ctx = staffBillingReadContext();
        Bill bill = bill(ctx, billId, "get");
        UnitBillingBrief unit = unitMap(ctx, List.of(bill.getUnitId())).get(bill.getUnitId());
        BillingDtos.BillResponse response = billResponse(bill, unit);
        List<PaymentRow> payments = repository.listPaymentsByBill(ctx.tenantId(), billId);
        List<AdjustmentRow> adjustments = repository.listAdjustmentsByBill(ctx.tenantId(), billId);
        Map<UUID, String> operatorNames = internalAccountQueryService.findDisplayNames(ctx.tenantId(),
                adjustments.stream().map(AdjustmentRow::operatorId).filter(java.util.Objects::nonNull).toList());
        return new BillingDtos.BillDetailResponse(
                response.id(), response.no(), response.unitId(), response.unitName(), response.ownerName(),
                response.feeType(), response.periodStart(), response.periodEnd(), response.basis(),
                response.amount(), response.paidAmount(), response.unpaidAmount(), response.dueDate(),
                response.status(), response.confirmedAt(), response.cancelledAt(), response.version(),
                payments.stream().map(payment -> paymentSummary(ctx, payment)).toList(),
                adjustments.stream().map(row -> adjustmentSummary(row, operatorNames.get(row.operatorId()))).toList(),
                null, null);
    }

    @Transactional
    public BillingDtos.PaymentResponse registerPayment(BillingDtos.PaymentCreateRequest request,
                                                        String idempotencyKey) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        if (!PAYMENT_METHODS.contains(request.method())) {
            throw bad("INVALID_PAYMENT_METHOD", "收款方式无效");
        }
        String key = scopedKey(ctx, "registerPayment", idempotencyKey);
        String requestJson = json(request);
        var replay = claimOrReplay(ctx, key, hash(requestJson));
        if (replay != null) return read(replay, BillingDtos.PaymentResponse.class);

        BigDecimal amount = money(request.amount());
        BigDecimal allocated = request.allocations().stream().map(BillingDtos.PaymentAllocationRequest::amount)
                .map(this::money).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (allocated.compareTo(amount) != 0) {
            throw bad("ALLOCATION_MISMATCH", "分配金额之和必须等于收款金额");
        }
        List<UUID> ids = request.allocations().stream().map(BillingDtos.PaymentAllocationRequest::billId).toList();
        if (new LinkedHashSet<>(ids).size() != ids.size()) {
            throw bad("ALLOCATION_MISMATCH", "同一账单不能重复分配");
        }
        List<Bill> bills = repository.findBillsForUpdate(ctx.tenantId(), ids);
        if (bills.size() != ids.size()) {
            Set<UUID> foundIds = bills.stream().map(Bill::getId).collect(Collectors.toSet());
            UUID missingBill = ids.stream().filter(id -> !foundIds.contains(id)).findFirst().orElse(null);
            throw notFound(ctx, "bill", missingBill, "register", "账单不存在");
        }
        Map<UUID, Bill> byId = bills.stream().collect(Collectors.toMap(Bill::getId, Function.identity()));
        for (var allocation : request.allocations()) {
            Bill target = byId.get(allocation.billId());
            if (!Set.of(Bill.STATUS_CONFIRMED_UNPAID, Bill.STATUS_PARTIALLY_PAID).contains(target.getStatus())
                    || money(allocation.amount()).compareTo(target.getUnpaidAmount()) > 0) {
                throw bad("ALLOCATION_MISMATCH", "分配金额超过账单未缴余额或账单状态不可缴费");
            }
        }
        Instant now = Instant.now();
        PaymentRow payment = new PaymentRow(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), amount,
                request.paidAt(), request.method(), blank(request.reference()), blank(request.note()),
                ctx.operatorId(), now, 0L);
        repository.insertPayment(payment);
        List<BillingDtos.PaymentAllocationSummary> summaries = new ArrayList<>();
        List<AllocationRow> allocationRows = new ArrayList<>();
        List<BillAmountUpdate> billUpdates = new ArrayList<>();
        for (var allocation : request.allocations()) {
            Bill target = byId.get(allocation.billId());
            BigDecimal value = money(allocation.amount());
            AllocationRow row = new AllocationRow(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                    payment.id(), target.getId(), value, now);
            allocationRows.add(row);
            BigDecimal paid = target.getPaidAmount().add(value);
            BigDecimal unpaid = target.getAmount().subtract(paid);
            billUpdates.add(new BillAmountUpdate(target.getId(), paid, unpaid,
                    unpaid.signum() == 0 ? Bill.STATUS_PAID : Bill.STATUS_PARTIALLY_PAID,
                    target.getVersion()));
            summaries.add(new BillingDtos.PaymentAllocationSummary(row.id(), target.getId(), target.getNo(), formatMoney(value)));
        }
        repository.insertAllocations(allocationRows);
        if (Arrays.stream(repository.updateBillAmounts(ctx.tenantId(), billUpdates, now)).anyMatch(count -> count != 1)) {
            throw conflict("STATE_CONFLICT", "账单状态已变化");
        }
        // 发布账单缴清事件：collection 模块消费以完成催缴任务 + 履行缴费承诺
        for (BillAmountUpdate update : billUpdates) {
            if (Bill.STATUS_PAID.equals(update.status())) {
                eventPublisher.publishEvent(new BillPaidEvent(ctx.tenantId(), ctx.communityId(), update.billId()));
            }
        }
        BillingDtos.PaymentResponse response = paymentResponse(payment, summaries);
        repository.completeIdempotency(ctx.tenantId(), key, json(response));
        log.info("payment_registered tenantId={} paymentId={} amount={} method={} operatorId={} paidAt={} allocations={}",
                ctx.tenantId(), payment.id(), amount, payment.method(), ctx.operatorId(), payment.paidAt(), summaries);
        return response;
    }

    @Transactional(readOnly = true)
    public BillingDtos.PaymentResponse getPayment(UUID paymentId) {
        TenantContext ctx = staffBillingReadContext();
        PaymentRow payment = repository.findPayment(ctx.tenantId(), paymentId)
                .orElseThrow(() -> notFound(ctx, "payment", paymentId, "get", "缴费记录不存在"));
        return paymentResponse(payment, allocationSummaries(ctx, payment.id()));
    }

    @Transactional
    public BillingDtos.PaymentAdjustmentResponse createPaymentAdjustment(
            UUID paymentId, BillingDtos.PaymentAdjustmentCreateRequest request, String idempotencyKey) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        if (!ADJUSTMENT_TYPES.contains(request.type())) {
            throw bad("INVALID_ADJUSTMENT_TYPE", "更正类型无效");
        }
        String key = scopedKey(ctx, "adjustPayment", idempotencyKey);
        var replay = claimOrReplay(ctx, key, hash(paymentId + ":" + json(request)));
        if (replay != null) return read(replay, BillingDtos.PaymentAdjustmentResponse.class);
        PaymentRow payment = repository.findPayment(ctx.tenantId(), paymentId)
                .orElseThrow(() -> notFound(ctx, "payment", paymentId, "adjustment", "缴费记录不存在"));
        List<AllocationRow> allocations = repository.listAllocations(ctx.tenantId(), paymentId);
        List<UUID> billIds = allocations.stream().map(AllocationRow::billId).distinct().toList();
        List<Bill> lockedBills = repository.findBillsForUpdate(ctx.tenantId(), billIds);
        if (lockedBills.size() != billIds.size()) {
            Set<UUID> foundIds = lockedBills.stream().map(Bill::getId).collect(Collectors.toSet());
            UUID missingBill = billIds.stream().filter(id -> !foundIds.contains(id)).findFirst().orElse(null);
            throw notFound(ctx, "bill", missingBill, "adjustment", "账单不存在");
        }
        Map<UUID, Bill> lockedById = lockedBills.stream()
                .collect(Collectors.toMap(Bill::getId, Function.identity()));
        Map<UUID, BigDecimal> adjustedByBill = repository.adjustedAmounts(ctx.tenantId(), paymentId, billIds);
        BigDecimal remaining = money(request.amount());
        BigDecimal available = allocations.stream()
                .map(row -> row.amount().subtract(adjustedByBill.getOrDefault(row.billId(), BigDecimal.ZERO)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (remaining.compareTo(available) > 0) {
            throw bad("ADJUSTMENT_EXCEEDS_PAID", "冲销或更正金额超过可调整实缴金额");
        }
        Instant now = Instant.now();
        UUID responseId = UUID.randomUUID();
        boolean first = true;
        List<AdjustmentRow> adjustmentRows = new ArrayList<>();
        List<BillAmountUpdate> billUpdates = new ArrayList<>();
        for (AllocationRow allocation : allocations) {
            if (remaining.signum() == 0) break;
            BigDecimal rowAvailable = allocation.amount()
                    .subtract(adjustedByBill.getOrDefault(allocation.billId(), BigDecimal.ZERO));
            BigDecimal chunk = remaining.min(rowAvailable);
            if (chunk.signum() <= 0) continue;
            Bill target = lockedById.get(allocation.billId());
            if (target.getPaidAmount().compareTo(chunk) < 0) {
                throw bad("ADJUSTMENT_EXCEEDS_PAID", "调整后账单实缴金额不得为负");
            }
            UUID adjustmentId = first ? responseId : UUID.randomUUID();
            first = false;
            adjustmentRows.add(new AdjustmentRow(adjustmentId, ctx.tenantId(), ctx.communityId(),
                    paymentId, target.getId(), request.type(), chunk, request.reason().trim(),
                    ctx.operatorId(), now, 0L));
            BigDecimal paid = target.getPaidAmount().subtract(chunk);
            BigDecimal unpaid = target.getAmount().subtract(paid);
            String status = paid.signum() == 0 ? Bill.STATUS_CONFIRMED_UNPAID : Bill.STATUS_PARTIALLY_PAID;
            billUpdates.add(new BillAmountUpdate(target.getId(), paid, unpaid, status,
                    target.getVersion()));
            target.setPaidAmount(paid);
            target.setUnpaidAmount(unpaid);
            target.setStatus(status);
            remaining = remaining.subtract(chunk);
        }
        if (remaining.signum() != 0) {
            throw bad("ADJUSTMENT_EXCEEDS_PAID", "冲销或更正金额超过可调整实缴金额");
        }
        repository.insertAdjustments(adjustmentRows);
        if (Arrays.stream(repository.updateBillAmounts(ctx.tenantId(), billUpdates, now)).anyMatch(count -> count != 1)) {
            throw conflict("STATE_CONFLICT", "账单状态已变化");
        }
        BillingDtos.PaymentAdjustmentResponse response = new BillingDtos.PaymentAdjustmentResponse(
                responseId, paymentId, request.type(), formatMoney(request.amount()), request.reason().trim(), now);
        repository.completeIdempotency(ctx.tenantId(), key, json(response));
        log.info("payment_adjusted tenantId={} adjustmentId={} paymentId={} billIds={} type={} amount={} reason={} operatorId={}",
                ctx.tenantId(), responseId, paymentId, billIds, request.type(), request.amount(), request.reason(), ctx.operatorId());
        return response;
    }

    @Transactional
    public BillingDtos.BillResponse cancelBill(UUID billId, BillingDtos.BillCancelRequest request,
                                                String idempotencyKey, String ifMatch) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        String key = scopedKey(ctx, "cancelBill", idempotencyKey);
        var replay = claimOrReplay(ctx, key, hash(billId + ":" + json(request) + ":" + ifMatch));
        if (replay != null) return read(replay, BillingDtos.BillResponse.class);
        Bill current = repository.findBillsForUpdate(ctx.tenantId(), List.of(billId)).stream()
                .findFirst().orElseThrow(() -> notFound(ctx, "bill", billId, "cancel", "账单不存在"));
        long version = parseVersion(ifMatch);
        if (!Bill.STATUS_CONFIRMED_UNPAID.equals(current.getStatus()) || repository.billHasPaymentHistory(ctx.tenantId(), billId)) {
            throw conflict("BILL_CANNOT_CANCEL", "仅无缴费记录的未缴正式账单可以取消");
        }
        if (repository.cancelBill(ctx.tenantId(), billId, version, request.reason().trim(), Instant.now()) != 1) {
            throw conflict("VERSION_CONFLICT", "账单已被其他操作更新");
        }
        // 发布账单取消事件：collection 模块消费以取消催缴任务 + 失效催缴函审批
        eventPublisher.publishEvent(new BillCancelledEvent(ctx.tenantId(), ctx.communityId(), billId));
        Bill cancelled = bill(ctx, billId, "cancel");
        UnitBillingBrief unit = unitMap(ctx, List.of(cancelled.getUnitId())).get(cancelled.getUnitId());
        BillingDtos.BillResponse response = billResponse(cancelled, unit);
        repository.completeIdempotency(ctx.tenantId(), key, json(response));
        return response;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BillingDtos.ArrearsPage listArrears(String feeType, UUID unitId, UUID ownerAccountId,
                                                LocalDate periodStart, LocalDate periodEnd,
                                                int minDays, Integer maxDays, long offset, int limit) {
        TenantContext ctx = staffBillingReadContext();
        if (feeType != null) validateFeeType(feeType);
        if (periodStart != null && periodEnd != null && periodEnd.isBefore(periodStart)) {
            throw bad("INVALID_PERIOD", "账期结束日期不得早于开始日期");
        }
        if (maxDays != null && maxDays < minDays) {
            throw bad("INVALID_ARREARS_RANGE", "最多逾期天数不得小于最少逾期天数");
        }
        Collection<UUID> unitIds = arrearsUnitIds(ctx, unitId, ownerAccountId);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        List<Bill> bills = repository.listArrears(ctx.tenantId(), feeType, unitIds,
                periodStart, periodEnd, minDays, maxDays, today, offset, limit);
        BillingRepository.ArrearsStageCountsRow counts = repository.arrearsStageCounts(
                ctx.tenantId(), feeType, unitIds, periodStart, periodEnd, minDays, maxDays, today);
        Map<UUID, UnitBillingBrief> units = unitMap(ctx, bills.stream().map(Bill::getUnitId).toList());
        List<BillingDtos.ArrearsItemResponse> items = bills.stream().map(bill -> {
            UnitBillingBrief unit = units.get(bill.getUnitId());
            return new BillingDtos.ArrearsItemResponse(bill.getId(), bill.getNo(),
                    unit == null ? "" : unit.unitName(), unit == null ? null : unit.primaryPayerName(),
                    bill.getFeeType(), bill.getDueDate(), formatMoney(bill.getUnpaidAmount()),
                    Math.max(0, (int) java.time.temporal.ChronoUnit.DAYS.between(bill.getDueDate(), today)),
                    null, null);
        }).toList();
        return new BillingDtos.ArrearsPage(offset, limit, counts.total(), today,
                new BillingDtos.ArrearsStageCounts(counts.days1To6(), counts.days7To14(),
                        counts.days15To29(), counts.days30Plus()), items);
    }

    private Collection<UUID> arrearsUnitIds(TenantContext ctx, UUID unitId, UUID ownerAccountId) {
        if (ownerAccountId == null) {
            return unitId == null ? null : List.of(unitId);
        }
        List<UUID> ownerUnitIds = propertyQueryService.listUnits(ctx.tenantId(), null).stream()
                .filter(unit -> ownerAccountId.equals(unit.primaryPayerId()))
                .map(UnitBillingBrief::unitId).toList();
        if (unitId == null) {
            return ownerUnitIds;
        }
        return ownerUnitIds.contains(unitId) ? List.of(unitId) : List.of();
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public BillingDtos.BillTrendResponse billTrend(String startMonth, String endMonth) {
        TenantContext ctx = staffBillingReadContext();
        Instant asOf = Instant.now();
        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        java.time.YearMonth end;
        java.time.YearMonth start;
        try {
            if (startMonth == null && endMonth == null) {
                end = java.time.YearMonth.from(asOf.atZone(zone));
                start = end.minusMonths(5);
            } else {
                if (startMonth == null || endMonth == null
                        || !startMonth.matches("[0-9]{4}-(0[1-9]|1[0-2])")
                        || !endMonth.matches("[0-9]{4}-(0[1-9]|1[0-2])")) {
                    throw bad("INVALID_PERIOD", "起止月份必须同时提供，格式为 YYYY-MM");
                }
                start = java.time.YearMonth.parse(startMonth);
                end = java.time.YearMonth.parse(endMonth);
            }
        } catch (java.time.format.DateTimeParseException ex) {
            throw bad("INVALID_PERIOD", "月份格式必须为 YYYY-MM");
        }
        long count = java.time.temporal.ChronoUnit.MONTHS.between(start, end) + 1;
        if (count < 1 || count > 12 || start.getYear() < 1) {
            throw bad("INVALID_PERIOD", "统计范围必须为连续 1～12 个月");
        }
        var rows = repository.receiptTrend(ctx, start.atDay(1).atStartOfDay(zone).toInstant(),
                end.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant(), asOf);
        List<BillingDtos.ReceiptMonth> months = new ArrayList<>();
        for (java.time.YearMonth month = start; !month.isAfter(end); month = month.plusMonths(1)) {
            String key = month.toString();
            months.add(new BillingDtos.ReceiptMonth(key,
                    receiptAmounts(rows.stream().filter(row -> key.equals(row.month())).toList())));
        }
        var channels = List.of("CASH", "BANK_TRANSFER", "WECHAT", "ALIPAY", "OTHER").stream()
                .map(method -> new BillingDtos.ReceiptChannel(method,
                        receiptAmounts(rows.stream().filter(row -> method.equals(row.method())).toList())))
                .toList();
        var stats = repository.stats(ctx.tenantId(), start.atDay(1), end.atEndOfMonth(),
                asOf.atZone(zone).toLocalDate());
        BigDecimal rate = stats.confirmed().signum() == 0 ? BigDecimal.ZERO
                : stats.collected().multiply(new BigDecimal("100"))
                .divide(stats.confirmed(), 2, RoundingMode.HALF_UP).stripTrailingZeros();
        var collection = new BillingDtos.CollectionRateStats(start.atDay(1), end.atEndOfMonth(),
                formatMoney(stats.confirmed()), formatMoney(stats.collected()), rate,
                formatMoney(rows.stream().map(BillingRepository.ReceiptTrendRow::registered)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)),
                formatMoney(stats.cancelled()), formatMoney(stats.notDue()));
        return new BillingDtos.BillTrendResponse("Asia/Shanghai", start.toString(), end.toString(),
                asOf, months, channels, receiptAmounts(rows), collection);
    }

    private BillingDtos.ReceiptAmounts receiptAmounts(List<BillingRepository.ReceiptTrendRow> rows) {
        BigDecimal registered = rows.stream().map(BillingRepository.ReceiptTrendRow::registered)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal adjusted = rows.stream().map(BillingRepository.ReceiptTrendRow::adjusted)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new BillingDtos.ReceiptAmounts(formatMoney(registered), formatMoney(adjusted),
                formatMoney(registered.subtract(adjusted)));
    }

    @Transactional(readOnly = true)
    public BillingDtos.CollectionRateStats collectionRate(LocalDate start, LocalDate end) {
        TenantContext ctx = staffBillingReadContext();
        if (end.isBefore(start)) throw bad("INVALID_PERIOD", "统计结束日期不得早于开始日期");
        var stats = repository.stats(ctx.tenantId(), start, end, LocalDate.now());
        BigDecimal rate = stats.confirmed().signum() == 0 ? BigDecimal.ZERO
                : stats.collected().multiply(new BigDecimal("100"))
                .divide(stats.confirmed(), 2, RoundingMode.HALF_UP).stripTrailingZeros();
        return new BillingDtos.CollectionRateStats(start, end, formatMoney(stats.confirmed()),
                formatMoney(stats.collected()), rate, formatMoney(repository.cashReceived(ctx.tenantId(), start, end)),
                formatMoney(stats.cancelled()), formatMoney(stats.notDue()));
    }

    @Transactional(readOnly = true)
    public BillingDtos.OwnerBillPage listOwnerBills(String status, long offset, int limit) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        if (status != null) validateBillStatus(status);
        List<OwnerUnitAccess> access = propertyQueryService.listOwnerUnits(ctx.tenantId(), ctx.operatorId());
        List<UUID> unitIds = access.stream().map(OwnerUnitAccess::unitId).toList();
        List<Bill> bills = repository.listOwnerBills(ctx.tenantId(), unitIds, status, offset, limit);
        return new BillingDtos.OwnerBillPage(offset, limit,
                repository.countOwnerBills(ctx.tenantId(), unitIds, status),
                bills.stream().map(this::ownerBillResponse).toList());
    }

    @Transactional(readOnly = true)
    public BillingDtos.OwnerBillDetailResponse getOwnerBill(UUID billId) {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        Bill bill = repository.findBill(ctx.tenantId(), billId)
                .orElseThrow(() -> forbidden(ctx, "owner_bill", billId, "get", "无权访问该账单"));
        OwnerUnitAccess access = propertyQueryService.listOwnerUnits(ctx.tenantId(), ctx.operatorId()).stream()
                .filter(item -> item.unitId().equals(bill.getUnitId())).findFirst()
                .orElseThrow(() -> forbidden(ctx, "owner_bill", billId, "get", "无权访问该账单"));
        BillingDtos.OwnerBillResponse response = ownerBillResponse(bill);
        String paymentMethod = null;
        String voucherReference = null;
        List<String> adjustmentNotes = null;
        if (access.primaryPayer()) {
            List<PaymentRow> payments = repository.listPaymentsByBill(ctx.tenantId(), billId);
            PaymentRow latest = payments.stream().max(Comparator.comparing(PaymentRow::paidAt)).orElse(null);
            if (latest != null) {
                paymentMethod = latest.method();
                voucherReference = latest.reference();
            }
            adjustmentNotes = repository.listAdjustmentsByBill(ctx.tenantId(), billId)
                    .stream().map(AdjustmentRow::reason).toList();
        }
        return new BillingDtos.OwnerBillDetailResponse(
                response.id(), response.feeType(), response.periodStart(), response.periodEnd(),
                response.amount(), response.paidAmount(), response.unpaidAmount(), response.dueDate(),
                response.status(), bill.getBasis(), paymentMethod, voucherReference, adjustmentNotes);
    }

    private BillingDtos.BillPreviewItem previewItem(TenantContext ctx, BillingDtos.BillPreviewRequest request,
                                                     UnitBillingBrief unit, ChargeStandardRow standard) {
        if (repository.activeBillExists(ctx.tenantId(), unit.unitId(), request.feeType(),
                request.periodStart(), request.periodEnd())) {
            return errorItem(unit, "DUPLICATE_BILL", "同一房屋、费用类型和账期已存在有效账单");
        }
        if (standard == null) return errorItem(unit, "MISSING_STANDARD", "目标账期没有适用的收费标准");
        if (unit.primaryPayerId() == null) return errorItem(unit, "NO_PAYER", "房屋没有有效主要缴费责任人");
        BigDecimal amount;
        String basis;
        if ("PROPERTY_FEE".equals(request.feeType())) {
            if (unit.area() == null || unit.area().signum() == 0) return errorItem(unit, "MISSING_AREA", "房屋缺少面积");
            int months = months(request.periodStart(), request.periodEnd());
            amount = unit.area().multiply(standard.unitPrice()).multiply(BigDecimal.valueOf(months));
            basis = decimal(unit.area()) + "㎡ × " + standard.unitPrice().setScale(2).toPlainString()
                    + "元/㎡·月 × " + months + "月";
        } else {
            amount = standard.unitPrice();
            basis = "周期固定金额 " + standard.unitPrice().setScale(2).toPlainString() + "元/"
                    + periodLabel(standard.billingPeriod());
        }
        amount = money(amount);
        return new BillingDtos.BillPreviewItem(unit.unitId(), unit.unitName(), basis,
                formatMoney(amount), true, null, null);
    }

    private BillingDtos.BillPreviewItem errorItem(UnitBillingBrief unit, String code, String message) {
        return new BillingDtos.BillPreviewItem(unit.unitId(), unit.unitName(), null, null,
                false, code, message);
    }

    private int months(LocalDate start, LocalDate end) {
        YearMonth a = YearMonth.from(start); YearMonth b = YearMonth.from(end);
        return (int) java.time.temporal.ChronoUnit.MONTHS.between(a, b) + 1;
    }

    private String periodLabel(String period) {
        return switch (period) { case "MONTH" -> "月"; case "QUARTER" -> "季"; default -> "年"; };
    }

    private Map<UUID, UnitBillingBrief> unitMap(TenantContext ctx, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return propertyQueryService.listUnits(ctx.tenantId(), new LinkedHashSet<>(ids)).stream()
                .collect(Collectors.toMap(UnitBillingBrief::unitId, Function.identity()));
    }

    private BillingDtos.BillResponse billResponse(Bill bill, UnitBillingBrief unit) {
        return new BillingDtos.BillResponse(bill.getId(), bill.getNo(), bill.getUnitId(),
                unit == null ? "" : unit.unitName(), unit == null ? null : unit.primaryPayerName(),
                bill.getFeeType(), bill.getPeriodStart(), bill.getPeriodEnd(), bill.getBasis(),
                formatMoney(bill.getAmount()), formatMoney(bill.getPaidAmount()), formatMoney(bill.getUnpaidAmount()),
                bill.getDueDate(), bill.getStatus(), bill.getConfirmedAt(), bill.getCancelledAt(),
                String.valueOf(bill.getVersion()));
    }

    private BillingDtos.OwnerBillResponse ownerBillResponse(Bill bill) {
        return new BillingDtos.OwnerBillResponse(bill.getId(), bill.getFeeType(), bill.getPeriodStart(),
                bill.getPeriodEnd(), formatMoney(bill.getAmount()), formatMoney(bill.getPaidAmount()),
                formatMoney(bill.getUnpaidAmount()), bill.getDueDate(), bill.getStatus());
    }

    private BillingDtos.PaymentSummary paymentSummary(TenantContext ctx, PaymentRow payment) {
        return new BillingDtos.PaymentSummary(payment.id(), formatMoney(payment.amount()), payment.paidAt(),
                payment.method(), payment.reference(), allocationSummaries(ctx, payment.id()));
    }

    private BillingDtos.AdjustmentSummary adjustmentSummary(AdjustmentRow row, String operatorName) {
        return new BillingDtos.AdjustmentSummary(row.id(), row.type(), formatMoney(row.amount()),
                row.reason(), operatorName, row.createdAt());
    }

    private List<BillingDtos.PaymentAllocationSummary> allocationSummaries(TenantContext ctx, UUID paymentId) {
        return repository.listAllocations(ctx.tenantId(), paymentId).stream().map(row -> {
            Bill bill = repository.findBill(ctx.tenantId(), row.billId()).orElseThrow();
            return new BillingDtos.PaymentAllocationSummary(row.id(), row.billId(), bill.getNo(), formatMoney(row.amount()));
        }).toList();
    }

    private BillingDtos.PaymentResponse paymentResponse(PaymentRow row,
                                                         List<BillingDtos.PaymentAllocationSummary> allocations) {
        return new BillingDtos.PaymentResponse(row.id(), formatMoney(row.amount()), row.paidAt(), row.method(),
                row.reference(), row.note(), allocations, String.valueOf(row.version()));
    }

    private ChargeStandardRow standard(TenantContext ctx, UUID id, String action) {
        return repository.findChargeStandard(ctx.tenantId(), id)
                .orElseThrow(() -> notFound(ctx, "charge_standard", id, action, "收费标准不存在"));
    }

    private Bill bill(TenantContext ctx, UUID id, String action) {
        return repository.findBill(ctx.tenantId(), id)
                .orElseThrow(() -> notFound(ctx, "bill", id, action, "账单不存在"));
    }

    private BillingDtos.ChargeStandardResponse standardResponse(ChargeStandardRow row) {
        return new BillingDtos.ChargeStandardResponse(row.id(), row.name(), row.feeType(),
                formatMoney(row.unitPrice()), row.billingPeriod(), row.status(), row.effectiveFrom(),
                row.effectiveTo(), String.valueOf(row.version()));
    }

    private String claimOrReplay(TenantContext ctx, String key, String requestHash) {
        if (repository.tryClaimIdempotency(ctx.tenantId(), key, requestHash, Instant.now())) return null;
        var row = repository.findIdempotency(ctx.tenantId(), key)
                .orElseThrow(() -> conflict("TASK_IN_PROGRESS", "请求正在处理中"));
        if (!row.requestHash().equals(requestHash)) {
            throw conflict("IDEMPOTENCY_CONFLICT", "相同幂等键对应了不同请求");
        }
        if (!"COMPLETED".equals(row.status()) || row.response() == null) {
            throw conflict("TASK_IN_PROGRESS", "请求正在处理中");
        }
        return row.response();
    }

    private String scopedKey(TenantContext ctx, String operation, String value) {
        String rawKey = requiredKey(value);
        return operation + ":" + hash(ctx.operatorId() + ":" + rawKey);
    }

    private String requiredKey(String value) {
        if (value == null || value.isBlank() || value.length() > 64) {
            throw bad("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key 必填且不超过 64 字符");
        }
        return value.trim();
    }

    private long parseVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) throw bad("INVALID_VERSION", "If-Match 必填");
        String value = ifMatch.replace("W/", "").replace("\"", "").trim();
        try { return Long.parseLong(value); } catch (NumberFormatException ex) {
            throw bad("INVALID_VERSION", "If-Match 版本格式无效");
        }
    }

    private void validateFeeType(String value) {
        if (!FEE_TYPES.contains(value)) throw bad("INVALID_FEE_TYPE", "费用类型无效");
    }

    private void validateBillingPeriod(String value) {
        if (!BILLING_PERIODS.contains(value)) throw bad("INVALID_BILLING_PERIOD", "收费周期无效");
    }

    private void validateBillStatus(String value) {
        if (!BILL_STATUSES.contains(value)) throw bad("INVALID_STATUS", "账单状态无效");
    }

    private void validateDates(LocalDate start, LocalDate end) {
        if (end != null && end.isBefore(start)) throw bad("INVALID_PERIOD", "生效结束日期不得早于开始日期");
    }

    private TenantContext staffBillingReadContext() {
        TenantContext ctx = context();
        repository.activateContext(ctx);
        List<String> roles = internalAccountQueryService.findActiveRolesInScope(
                ctx.tenantId(), ctx.communityId(), ctx.operatorId());
        if (!roles.contains("ROLE-001") && !roles.contains("ROLE-003")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号无权查看账单");
        }
        return ctx;
    }

    private TenantContext context() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        return ctx;
    }

    private BigDecimal money(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP); }
    private String formatMoney(BigDecimal value) { return value == null ? "0" : value.stripTrailingZeros().toPlainString(); }
    private String decimal(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private String blank(String value) { return value == null || value.isBlank() ? null : value.trim(); }

    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception ex) { throw new IllegalStateException("账务响应序列化失败", ex); }
    }

    private <T> T read(String value, Class<T> type) {
        try { return objectMapper.readValue(value, type); }
        catch (Exception ex) { throw new IllegalStateException("账务幂等响应反序列化失败", ex); }
    }

    private String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private BusinessException bad(String code, String message) { return new BusinessException(code, HttpStatus.BAD_REQUEST, message); }
    private BusinessException conflict(String code, String message) { return new BusinessException(code, HttpStatus.CONFLICT, message); }

    /**
     * 拒绝并记录结构化安全日志（security_event）。所有参数显式传入，不依赖 ThreadLocal。
     *
     * @param ctx        当前租户上下文（用于提取 operatorId）
     * @param targetType 被拒绝访问的资源类型（bill/payment/charge_standard/owner_bill/bill_preview）
     * @param targetId   被拒绝访问的资源 ID（不存在时传 null，日志输出 "n/a"）
     * @param action     执行的动作（get/cancel/adjustment/register/update/disable/generate）
     * @param message    业务错误消息
     */
    private BusinessException notFound(TenantContext ctx, String targetType, UUID targetId,
                                       String action, String message) {
        String tid = targetId == null ? "n/a" : targetId.toString();
        if (ctx != null) {
            log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED reason=not_found",
                    ctx.operatorId(), targetType, tid, action);
        }
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, message);
    }

    private BusinessException forbidden(TenantContext ctx, String targetType, UUID targetId,
                                        String action, String message) {
        String tid = targetId == null ? "n/a" : targetId.toString();
        if (ctx != null) {
            log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED reason=forbidden",
                    ctx.operatorId(), targetType, tid, action);
        }
        return new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, message);
    }

    private record OptionalStandard(ChargeStandardRow value) { }
}
