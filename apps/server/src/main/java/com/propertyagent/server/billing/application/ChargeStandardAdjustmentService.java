package com.propertyagent.server.billing.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.billing.dto.BillingDtos;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.billing.repository.BillingRepository.StandardAdjustmentRow;
import com.propertyagent.server.billing.repository.BillingRepository.ChargeStandardRow;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.time.ZoneId;
import java.util.UUID;
import java.util.Map;
import java.util.Set;

/**
 * 收费标准调整申请服务（16.d，FR-BILL-017）。
 *
 * <p>完整小工作流：ROLE-003 发起调价申请 → STATE-APR-001 审批（requires_role003）→
 * 批准后由 {@link ChargeStandardAdjustmentExecutor} 原子生效（旧行收口、新行插入、
 * history 追加）。不做回滚：回滚 = 再发一次反向调整申请；历史账单不回算。</p>
 */
@Service
public class ChargeStandardAdjustmentService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Set<String> STATUSES = Set.of("PENDING", "APPROVED", "REJECTED", "EXPIRED");

    private final BillingRepository repository;
    private final ApprovalRequestService approvals;
    private final AuditEventService audits;
    private final ObjectMapper mapper;

    public ChargeStandardAdjustmentService(BillingRepository repository, ApprovalRequestService approvals,
                                           AuditEventService audits, ObjectMapper mapper) {
        this.repository = repository;
        this.approvals = approvals;
        this.audits = audits;
        this.mapper = mapper;
    }

    /** 发起调价申请：同事务创建 PENDING 申请与 CHARGE_STANDARD_ADJUSTMENT 审批请求。 */
    @Transactional
    public BillingDtos.ChargeStandardAdjustmentResponse createAdjustment(
            BillingDtos.ChargeStandardAdjustmentCreateRequest request) {
        TenantContext ctx = currentContext();
        requireFinancialRole();
        repository.activateContext(ctx);
        ChargeStandardRow standard = repository.findChargeStandard(ctx.tenantId(), request.standardId())
                .orElseThrow(() -> notFound(ctx, "charge_standard", request.standardId(), "adjustment", "收费标准不存在"));
        if (!"ACTIVE".equals(standard.status())) {
            throw bad("STANDARD_NOT_ACTIVE", "仅启用中的收费标准可发起调价申请");
        }
        BigDecimal newPrice = request.newUnitPrice().setScale(2, RoundingMode.HALF_UP);
        if (newPrice.compareTo(standard.unitPrice()) == 0) {
            throw bad("PRICE_UNCHANGED", "新单价与当前单价相同，无需调整");
        }
        LocalDate today = LocalDate.now(SHANGHAI);
        if (request.effectiveFrom().isBefore(today)) {
            throw bad("INVALID_EFFECTIVE_FROM", "生效日期不得早于当日（Asia/Shanghai）");
        }
        if (request.effectiveFrom().isBefore(standard.effectiveFrom())) {
            throw bad("INVALID_EFFECTIVE_FROM", "生效日期不得早于原标准的生效开始日期");
        }
        if (standard.effectiveTo() != null && request.effectiveFrom().isAfter(standard.effectiveTo())) {
            throw bad("INVALID_EFFECTIVE_FROM", "生效日期晚于原标准的生效结束日期，请先收口或重新评估");
        }
        if (repository.findPendingAdjustmentByStandard(ctx.tenantId(), request.standardId()).isPresent()) {
            throw conflict("STATE_CONFLICT", "该收费标准已有待审批的调整申请");
        }
        Instant now = Instant.now();
        UUID adjustmentId = UUID.randomUUID();
        try {
                    repository.insertAdjustment(new StandardAdjustmentRow(adjustmentId, ctx.tenantId(), ctx.communityId(),
                            standard.id(), standard.name(), standard.feeType(), standard.billingPeriod(),
                            standard.unitPrice(), newPrice, request.effectiveFrom(), standard.version(), "PENDING",
                            ctx.operatorId(), null, null, null, 0L, now));
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // uq_charge_standard_adjustment_pending 兜底并发重复 PENDING
            throw conflict("STATE_CONFLICT", "该收费标准已有待审批的调整申请");
        }
        Map<String, Object> payloadMap = new LinkedHashMap<>();
        payloadMap.put("adjustmentId", adjustmentId.toString());
        payloadMap.put("standardId", standard.id().toString());
        payloadMap.put("standardName", standard.name());
        payloadMap.put("oldUnitPrice", standard.unitPrice().toPlainString());
        payloadMap.put("newUnitPrice", newPrice.toPlainString());
        payloadMap.put("effectiveFrom", request.effectiveFrom().toString());
        String payload = json(payloadMap);
        var approval = approvals.createChargeStandardAdjustment(ctx.tenantId(), ctx.communityId(),
                adjustmentId, standard.version(),
                "收费标准「" + standard.name() + "」调整至 " + newPrice.toPlainString() + " 元",
                payload, ctx.operatorId(), "财务人员");
        repository.setAdjustmentApproval(ctx.tenantId(), adjustmentId, approval.id());
        return adjustmentResponse(repository.findAdjustment(ctx.tenantId(), adjustmentId).orElseThrow());
    }

    /** 调整申请分页列表（ROLE-001/003 只读）。 */
    @Transactional(readOnly = true)
    public BillingDtos.ChargeStandardAdjustmentPage listAdjustments(String status,
                                                                    long offset, int limit) {
        TenantContext ctx = currentContext();
        repository.activateContext(ctx);
        if (status != null && !STATUSES.contains(status)) {
            throw bad("INVALID_STATUS", "调整申请状态无效");
        }
        return new BillingDtos.ChargeStandardAdjustmentPage(offset, limit,
                repository.countAdjustments(ctx.tenantId(), ctx.communityId(), status),
                repository.listAdjustments(ctx.tenantId(), ctx.communityId(), status, offset, limit)
                        .stream().map(this::adjustmentResponse).toList());
    }

    @Transactional(readOnly = true)
    public BillingDtos.ChargeStandardAdjustmentResponse getAdjustment(UUID adjustmentId) {
        TenantContext ctx = currentContext();
        repository.activateContext(ctx);
        return adjustmentResponse(repository.findAdjustment(ctx.tenantId(), adjustmentId)
                .orElseThrow(() -> notFound(ctx, "charge_standard_adjustment", adjustmentId, "get", "调整申请不存在")));
    }

    /** 单个收费标准的新旧代际历史（追加式）。 */
    @Transactional(readOnly = true)
    public BillingDtos.ChargeStandardHistoryPage listHistory(UUID standardId,
                                                             long offset, int limit) {
        TenantContext ctx = currentContext();
        repository.activateContext(ctx);
        repository.findChargeStandard(ctx.tenantId(), standardId)
                .orElseThrow(() -> notFound(ctx, "charge_standard", standardId, "history", "收费标准不存在"));
        return new BillingDtos.ChargeStandardHistoryPage(offset, limit,
                repository.countHistoryByStandard(ctx.tenantId(), ctx.communityId(), standardId),
                repository.listHistoryByStandard(ctx.tenantId(), ctx.communityId(), standardId, offset, limit)
                        .stream().map(row -> new BillingDtos.ChargeStandardHistoryResponse(row.id(),
                                row.adjustmentId(), row.standardName(), row.feeType(), row.billingPeriod(),
                                row.oldStandardId(), row.oldUnitPrice() == null ? null
                                        : row.oldUnitPrice().toPlainString(),
                                row.newStandardId(), row.newUnitPrice().toPlainString(),
                                row.effectiveFrom(), row.createdAt())).toList());
    }

    private BillingDtos.ChargeStandardAdjustmentResponse adjustmentResponse(StandardAdjustmentRow row) {
        return new BillingDtos.ChargeStandardAdjustmentResponse(row.id(), row.standardId(), row.standardName(),
                row.feeType(), row.billingPeriod(), row.oldUnitPrice().toPlainString(),
                row.newUnitPrice().toPlainString(), row.effectiveFrom(), row.status(), row.approvalId(),
                row.decidedBy(), row.decidedAt(), String.valueOf(row.version()), row.createdAt());
    }

    private static void requireFinancialRole() {
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext()
                .getAuthentication();
        var roles = authentication == null ? java.util.Set.<String>of()
                : authentication.getAuthorities().stream()
                        .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                        .collect(java.util.stream.Collectors.toSet());
        if (!roles.contains("ROLE-003")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅 ROLE-003 可发起收费标准调整申请");
        }
    }

    private static TenantContext currentContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception ex) { throw new IllegalStateException("调整申请载荷序列化失败", ex); }
    }

    private BusinessException bad(String code, String message) {
        return new BusinessException(code, HttpStatus.BAD_REQUEST, message);
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(code, HttpStatus.CONFLICT, message);
    }

    private BusinessException notFound(TenantContext ctx, String targetType, UUID targetId,
                                       String action, String message) {
        if (ctx != null) {
            org.slf4j.LoggerFactory.getLogger(ChargeStandardAdjustmentService.class)
                    .warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED reason=not_found",
                            ctx.operatorId(), targetType, targetId, action);
        }
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, message);
    }
}
