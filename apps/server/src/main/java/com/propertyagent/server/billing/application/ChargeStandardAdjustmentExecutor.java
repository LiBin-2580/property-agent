package com.propertyagent.server.billing.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.billing.repository.BillingRepository;
import com.propertyagent.server.billing.repository.BillingRepository.StandardAdjustmentRow;
import com.propertyagent.server.billing.repository.BillingRepository.ChargeStandardRow;
import com.propertyagent.server.billing.repository.BillingRepository.HistoryRow;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * CHARGE_STANDARD_ADJUSTMENT 审批执行器（16.d，FR-BILL-017）。
 *
 * <p>validate：申请仍 PENDING、标准仍 ACTIVE 且版本未变、生效日期仍合法。
 * execute：同事务原子生效——旧行 effective_to 收口（乐观锁）、新行插入（继承
 * 名称/费类型/周期与原结束日期）、history 追加、申请置 APPROVED 并审计。
 * 拒绝/过期等非批准终态由 {@link ChargeStandardAdjustmentTerminalListener} 处理，
 * 不产生任何 charge_standard 或 history 变化。</p>
 */
@Component
public class ChargeStandardAdjustmentExecutor implements ApprovalActionExecutor {

    public static final String ACTION_TYPE = "CHARGE_STANDARD_ADJUSTMENT";
    private static final Logger log = LoggerFactory.getLogger(ChargeStandardAdjustmentExecutor.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final BillingRepository repository;
    private final AuditEventService audits;

    public ChargeStandardAdjustmentExecutor(BillingRepository repository, AuditEventService audits) {
        this.repository = repository;
        this.audits = audits;
    }

    @Override
    public String actionType() {
        return ACTION_TYPE;
    }

    @Override
    public void validate(ApprovalActionContext context) {
        TenantContext ctx = new TenantContext(context.tenantId(), context.communityId(), context.actorId());
        repository.activateContext(ctx);
        StandardAdjustmentRow adjustment = repository.findAdjustment(context.tenantId(), context.targetId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "调整申请不存在"));
        if (!"PENDING".equals(adjustment.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "调整申请已处理，不能重复审批");
        }
        ChargeStandardRow standard = repository.findChargeStandard(context.tenantId(), adjustment.standardId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "收费标准已不存在"));
        if (!"ACTIVE".equals(standard.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "收费标准已停用，调整申请失效");
        }
        if (standard.version() != context.targetVersion()) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "收费标准已被其他操作更新");
        }
        if (LocalDate.now(SHANGHAI).isAfter(adjustment.effectiveFrom())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "生效日期已过，调整申请失效");
        }
    }

    @Override
    @Transactional
    public void execute(ApprovalActionContext context) {
        TenantContext ctx = new TenantContext(context.tenantId(), context.communityId(), context.actorId());
        repository.activateContext(ctx);
        StandardAdjustmentRow adjustment = repository.findAdjustment(context.tenantId(), context.targetId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "调整申请不存在"));
        ChargeStandardRow oldStandard = repository.findChargeStandard(context.tenantId(), adjustment.standardId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "收费标准已不存在"));
        LocalDate effectiveFrom = adjustment.effectiveFrom();
        Instant now = Instant.now();

        // 旧行收口：effective_to = 生效日前一天；乐观锁以申请时的版本为准
        ChargeStandardRow closed = new ChargeStandardRow(oldStandard.id(), oldStandard.tenantId(),
                oldStandard.communityId(), oldStandard.name(), oldStandard.feeType(), oldStandard.unitPrice(),
                oldStandard.billingPeriod(), oldStandard.effectiveFrom(), effectiveFrom.minusDays(1),
                oldStandard.status(), context.targetVersion(), oldStandard.createdBy(),
                oldStandard.createdAt(), context.actorId(), now);
        if (repository.updateChargeStandard(closed) != 1) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "收费标准已被其他操作更新");
        }

        // 新行生效：继承名称/费类型/周期与原结束日期，version 重新从 0 计
        ChargeStandardRow created = new ChargeStandardRow(UUID.randomUUID(), oldStandard.tenantId(),
                oldStandard.communityId(), oldStandard.name(), oldStandard.feeType(), adjustment.newUnitPrice(),
                oldStandard.billingPeriod(), effectiveFrom, oldStandard.effectiveTo(), "ACTIVE", 0L,
                context.actorId(), now, context.actorId(), now);
        repository.insertChargeStandard(created);

        repository.insertHistory(new HistoryRow(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                adjustment.id(), adjustment.standardName(), adjustment.feeType(), adjustment.billingPeriod(),
                oldStandard.id(), oldStandard.unitPrice(), created.id(), adjustment.newUnitPrice(),
                effectiveFrom, context.actorId(), now));

        if (repository.markAdjustmentDecided(ctx.tenantId(), adjustment.id(), "APPROVED",
                context.approvalRequestId(), context.actorId(), now) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "调整申请已处理，不能重复审批");
        }
        audits.append(adjustedAuditEvent(ctx, adjustment.id(), oldStandard.unitPrice(),
                adjustment.newUnitPrice(), effectiveFrom));
        log.info("收费标准调价已生效 adjustmentId={} oldPrice={} newPrice={} effectiveFrom={}",
                adjustment.id(), oldStandard.unitPrice(), adjustment.newUnitPrice(), effectiveFrom);
    }

    private OperationsEvent adjustedAuditEvent(TenantContext ctx, UUID adjustmentId, BigDecimal oldPrice,
                                               BigDecimal newPrice, LocalDate effectiveFrom) {
        Map<String, Object> auditContext = new LinkedHashMap<>();
        auditContext.put("oldUnitPrice", oldPrice.toPlainString());
        auditContext.put("newUnitPrice", newPrice.toPlainString());
        auditContext.put("effectiveFrom", effectiveFrom.toString());
        return new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), Instant.now(),
                AuditEvent.DOMAIN_BILLING, AuditEventService.ACTOR_STAFF, ctx.operatorId(), null, null,
                "CHARGE_STANDARD_ADJUSTED", null, "charge_standard_adjustment", adjustmentId,
                null, "ADJUSTED", AuditEvent.RESULT_SUCCESS, null, null, auditContext);
    }
}
