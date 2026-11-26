package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.api.StaffBillingQueryPort;
import com.propertyagent.server.billing.dto.BillingDtos;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 财务只读明细端口实现：复用账单、欠费、收费标准的既有只读服务，不新增 SQL。
 *
 * <p>角色与操作者在端口入口再次校验；列表固定前 20 条，调价历史只取前 10 个标准。</p>
 */
@Service
public class StaffBillingQueryPortImpl implements StaffBillingQueryPort {

    private static final int MAX_ROWS = 20;
    private static final int MAX_HISTORY_STANDARDS = 10;

    private final BillingApplicationService billing;
    private final ChargeStandardAdjustmentService adjustments;
    private final InternalAccountQueryService accounts;

    public StaffBillingQueryPortImpl(
            BillingApplicationService billing,
            ChargeStandardAdjustmentService adjustments,
            InternalAccountQueryService accounts) {
        this.billing = billing;
        this.adjustments = adjustments;
        this.accounts = accounts;
    }

    @Override
    @Transactional(readOnly = true)
    public BillResult queryBills(
            Set<String> roles,
            UUID operatorId,
            String feeType,
            String status,
            LocalDate periodStart,
            LocalDate periodEnd) {
        requireReadRoles(roles, operatorId);
        requirePeriod(periodStart, periodEnd);
        BillingDtos.BillPage page =
                billing.listBills(
                        feeType, status, null, periodStart, periodEnd, 0, MAX_ROWS);
        List<Bill> items =
                page.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                row ->
                                        new Bill(
                                                row.no(),
                                                row.feeType(),
                                                row.periodStart(),
                                                row.periodEnd(),
                                                row.amount(),
                                                row.paidAmount(),
                                                row.unpaidAmount(),
                                                row.dueDate(),
                                                row.status()))
                        .toList();
        return new BillResult(page.total(), items);
    }

    @Override
    @Transactional(readOnly = true)
    public ArrearsResult queryArrears(Set<String> roles, UUID operatorId, String feeType) {
        requireReadRoles(roles, operatorId);
        BillingDtos.ArrearsPage page =
                billing.listArrears(feeType, null, null, null, null, 0, null, 0, MAX_ROWS);
        List<ArrearsItem> items =
                page.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                row ->
                                        new ArrearsItem(
                                                row.billNo(),
                                                row.feeType(),
                                                row.dueDate(),
                                                row.unpaidAmount(),
                                                row.arrearsDays()))
                        .toList();
        var stages = page.stageCounts();
        return new ArrearsResult(
                page.asOfDate(),
                page.total(),
                new ArrearsStageCounts(
                        stages.days1To6(),
                        stages.days7To14(),
                        stages.days15To29(),
                        stages.days30Plus()),
                items);
    }

    @Override
    @Transactional(readOnly = true)
    public ChargeStandardResult queryChargeStandards(
            Set<String> roles, UUID operatorId, String feeType, String status, boolean includeHistory) {
        requireReadRoles(roles, operatorId);
        BillingDtos.ChargeStandardPage page =
                billing.listChargeStandards(null, feeType, status, 0, MAX_ROWS);
        List<ChargeStandard> items =
                page.items().stream()
                        .limit(MAX_ROWS)
                        .map(
                                row ->
                                        new ChargeStandard(
                                                row.name(),
                                                row.feeType(),
                                                row.unitPrice(),
                                                row.billingPeriod(),
                                                row.status(),
                                                row.effectiveFrom(),
                                                row.effectiveTo()))
                        .toList();
        if (!includeHistory) {
            return new ChargeStandardResult(page.total(), items, List.of(), false);
        }
        List<ChargeStandardHistory> history = new ArrayList<>();
        int examined = 0;
        for (var row : page.items()) {
            if (examined++ >= MAX_HISTORY_STANDARDS) break;
            var rows = adjustments.listHistory(row.id(), 0, 1).items();
            if (!rows.isEmpty()) {
                var latest = rows.get(0);
                history.add(
                        new ChargeStandardHistory(
                                latest.standardName(),
                                latest.feeType(),
                                latest.oldUnitPrice(),
                                latest.newUnitPrice(),
                                latest.effectiveFrom(),
                                latest.createdAt()));
            }
        }
        boolean truncated = page.total() > MAX_HISTORY_STANDARDS;
        return new ChargeStandardResult(page.total(), items, List.copyOf(history), truncated);
    }

    private void requireReadRoles(Set<String> roles, UUID operatorId) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException(
                    "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        if (!Objects.equals(ctx.operatorId(), operatorId)
                || roles == null
                || roles.stream()
                        .noneMatch(role -> "ROLE-001".equals(role) || "ROLE-003".equals(role))) {
            throw denied();
        }
        var active =
                accounts.findActiveRolesInScope(ctx.tenantId(), ctx.communityId(), ctx.operatorId());
        if (active.stream()
                .noneMatch(role -> "ROLE-001".equals(role) || "ROLE-003".equals(role))) {
            throw denied();
        }
    }

    private static void requirePeriod(LocalDate periodStart, LocalDate periodEnd) {
        if (periodStart == null && periodEnd == null) return;
        if (periodStart == null
                || periodEnd == null
                || periodEnd.isBefore(periodStart)
                || ChronoUnit.DAYS.between(periodStart, periodEnd) > 31) {
            throw new BusinessException(
                    "INVALID_TOOL_ARGUMENT", HttpStatus.UNPROCESSABLE_ENTITY, "账期范围需要澄清");
        }
    }

    private static BusinessException denied() {
        return new BusinessException(
                "TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无此查询工具");
    }
}
