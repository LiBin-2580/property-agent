package com.propertyagent.server.approval.application;

import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import org.springframework.stereotype.Component;

/**
 * Dashboard 待审批指标贡献者（M8-4d）。
 *
 * <p>只统计当前账号在审批待办列表中可见的项目；可见规则由审批应用服务统一维护。</p>
 */
@Component
public class PendingApprovalsContributor implements DashboardMetricContributor {

    private final ApprovalRequestApplicationService approvals;

    public PendingApprovalsContributor(ApprovalRequestApplicationService approvals) {
        this.approvals = approvals;
    }

    @Override
    public String metricKey() {
        return "pendingApprovals";
    }

    @Override
    public boolean isApplicable(DashboardContext context) {
        return approvals.hasVisiblePendingScope(context.roles(), context.operatorId());
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            return DashboardMetricResult.success(
                    Math.toIntExact(
                            approvals.countVisiblePending(context.roles(), context.operatorId())));
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
