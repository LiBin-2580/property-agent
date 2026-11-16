package com.propertyagent.server.workorder.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Dashboard 超时工单指标贡献者（M8-4d）。
 *
 * <p>仅 ROLE-001 和 ROLE-004（WORK_ORDER 域）可见。
 * ROLE-004 只统计分配给本人的超时工单。
 * 超时场景：
 * - PENDING_ACCEPTANCE：ASSIGNED 超过接单时限
 * - IN_PROGRESS：超过 expected_completion_at
 * - PENDING_INSPECTION：completed_at + inspection_timeout_hours 超时
 * 支持单工单 timeout override。</p>
 */
@Component
public class OverdueWorkOrdersContributor implements DashboardMetricContributor {

    private final JdbcTemplate jdbc;

    public OverdueWorkOrdersContributor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String metricKey() {
        return "overdueWorkOrders";
    }

    @Override
    public boolean isApplicable(DashboardContext context) {
        return context.allowedDomains() == null
                || context.allowedDomains().contains(AuditEventService.DOMAIN_WORK_ORDER);
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            if (!isApplicable(context)) {
                return DashboardMetricResult.success(0);
            }

            boolean onlySelf = context.allowedDomains() != null
                    && !context.roles().contains("ROLE-001");

            String sql =
                    "SELECT count(*) FROM work_order w "
                    + "LEFT JOIN work_order_timeout_settings s_default "
                    + "  ON s_default.tenant_id=w.tenant_id AND s_default.community_id=w.community_id "
                    + "  AND s_default.work_order_id IS NULL "
                    + "LEFT JOIN work_order_timeout_settings s_override "
                    + "  ON s_override.tenant_id=w.tenant_id AND s_override.community_id=w.community_id "
                    + "  AND s_override.work_order_id=w.id "
                    + "WHERE w.tenant_id=? AND w.community_id=? "
                    + (onlySelf ? "AND w.assigned_repairer_id=? " : "")
                    + "AND ("
                    // PENDING_ACCEPTANCE：ASSIGNED 超过接单时限
                    + "  (w.status='PENDING_ACCEPTANCE' AND EXISTS ("
                    + "    SELECT 1 FROM work_order_assignment a "
                    + "    WHERE a.work_order_id=w.id AND a.status='ASSIGNED' "
                    + "    AND a.assigned_at + (COALESCE(s_override.acceptance_timeout_minutes, s_default.acceptance_timeout_minutes, 30) * interval '1 minute') <= NOW()"
                    + "  )) "
                    // IN_PROGRESS：超过 expected_completion_at
                    + "  OR (w.status='IN_PROGRESS' AND w.expected_completion_at IS NOT NULL "
                    + "   AND w.expected_completion_at <= NOW())"
                    // PENDING_INSPECTION：completed_at + inspection_timeout_hours
                    + "  OR (w.status='PENDING_INSPECTION' AND w.completed_at IS NOT NULL "
                    + "   AND w.completed_at + (COALESCE(s_override.inspection_timeout_hours, s_default.inspection_timeout_hours, 24) * interval '1 hour') <= NOW())"
                    + ")";

            Integer count;
            if (onlySelf) {
                count = jdbc.queryForObject(sql, Integer.class,
                        context.tenantId(), context.communityId(), context.operatorId());
            } else {
                count = jdbc.queryForObject(sql, Integer.class,
                        context.tenantId(), context.communityId());
            }
            return DashboardMetricResult.success(count != null ? count : 0);
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
