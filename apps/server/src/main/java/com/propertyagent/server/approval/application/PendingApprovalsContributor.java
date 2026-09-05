package com.propertyagent.server.approval.application;

import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import com.propertyagent.server.approval.repository.ApprovalRequestRepository;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Dashboard 待审批指标贡献者（M8-4d）。
 *
 * <p>ROLE-001 全部审批；ROLE-003 仅 requires_role003=true（催缴恢复审批）；
 * 其他角色不可见（返回0）。</p>
 */
@Component
public class PendingApprovalsContributor implements DashboardMetricContributor {

    private final ApprovalRequestRepository repository;

    public PendingApprovalsContributor(ApprovalRequestRepository repository) {
        this.repository = repository;
    }

    @Override
    public String metricKey() {
        return "pendingApprovals";
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            if (context.roles().contains("ROLE-001")) {
                long count = repository.count(context.tenantId(), "PENDING", null, List.of(), false);
                return DashboardMetricResult.success((int) count);
            }
            if (context.roles().contains("ROLE-003")) {
                // ROLE-003 只看催缴恢复审批（requires_role003=true）
                long count = repository.count(context.tenantId(), "PENDING", null, List.of(true), false);
                return DashboardMetricResult.success((int) count);
            }
            // 其他角色不可见审批
            return DashboardMetricResult.success(0);
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
