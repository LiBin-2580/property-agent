package com.propertyagent.server.billing.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.DashboardArrearsSummary;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Dashboard 欠费摘要指标贡献者（M8-4d）。
 *
 * <p>仅 ROLE-001 和 ROLE-003（BILLING 域）可见。
 * 只统计已到期（due_date < today）的未缴账单。
 * 返回 DashboardArrearsSummary（operations.api 公开类型）。</p>
 */
@Component
public class ArrearsSummaryContributor implements DashboardMetricContributor {

    private final JdbcTemplate jdbc;

    public ArrearsSummaryContributor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String metricKey() {
        return "arrearsSummary";
    }

    @Override
    public boolean isApplicable(DashboardContext context) {
        return context.allowedDomains() == null
                || context.allowedDomains().contains(AuditEventService.DOMAIN_BILLING);
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            if (!isApplicable(context)) {
                return DashboardMetricResult.success(new DashboardArrearsSummary(0, "0"));
            }
            var row = jdbc.queryForMap(
                    "SELECT count(*) AS cnt, COALESCE(SUM(unpaid_amount), 0) AS unpaid "
                            + "FROM bill WHERE tenant_id=? AND status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID') "
                            + "AND due_date < CURRENT_DATE",
                    context.tenantId());
            int count = ((Number) row.get("cnt")).intValue();
            BigDecimal unpaid = (BigDecimal) row.get("unpaid");
            return DashboardMetricResult.success(new DashboardArrearsSummary(count, unpaid.toPlainString()));
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
