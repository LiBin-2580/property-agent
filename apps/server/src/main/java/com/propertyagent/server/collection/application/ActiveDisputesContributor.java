package com.propertyagent.server.collection.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Dashboard 服务争议指标贡献者（M8-4d）。
 *
 * <p>仅 ROLE-001 和 ROLE-003（COLLECTION 域）可见。
 * 其他角色返回0。</p>
 */
@Component
public class ActiveDisputesContributor implements DashboardMetricContributor {

    private final JdbcTemplate jdbc;

    public ActiveDisputesContributor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String metricKey() {
        return "activeDisputes";
    }

    @Override
    public boolean isApplicable(DashboardContext context) {
        return context.allowedDomains() == null
                || context.allowedDomains().contains(AuditEventService.DOMAIN_COLLECTION);
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            if (!isApplicable(context)) {
                return DashboardMetricResult.success(0);
            }
            Integer count = jdbc.queryForObject(
                    "SELECT count(*) FROM service_dispute WHERE tenant_id=? "
                            + "AND status IN ('OPEN','SERVICE_RESOLVED','RECOVERY_PENDING')",
                    Integer.class, context.tenantId());
            return DashboardMetricResult.success(count != null ? count : 0);
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
