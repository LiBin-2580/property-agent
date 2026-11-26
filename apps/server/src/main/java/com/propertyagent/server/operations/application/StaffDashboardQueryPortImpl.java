package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.StaffDashboardQueryPort;
import com.propertyagent.server.operations.api.StaffDashboardRoleEligibilityPort;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 运营看板只读端口实现：复用既有看板聚合与动态查询，不新增 SQL。
 *
 * <p>仅 ROLE-001；显式 roles 传入看板服务，避免内部工具请求缺少 SecurityContext 时
 * 把所有指标误判为“不适用”。指标来自 summary，健康度与动态来自 operations。</p>
 */
@Service
public class StaffDashboardQueryPortImpl implements StaffDashboardQueryPort {

    private static final int MAX_ACTIVITY = 10;

    private final DashboardQueryService summaryService;
    private final DashboardOperationsService operationsService;
    private final StaffDashboardRoleEligibilityPort roleEligibility;

    public StaffDashboardQueryPortImpl(
            DashboardQueryService summaryService,
            DashboardOperationsService operationsService,
            StaffDashboardRoleEligibilityPort roleEligibility) {
        this.summaryService = summaryService;
        this.operationsService = operationsService;
        this.roleEligibility = roleEligibility;
    }

    @Override
    @Transactional(readOnly = true)
    public Result queryOverview(Set<String> roles, UUID operatorId, boolean includeActivity) {
        TenantContext context = TenantContext.current();
        if (context == null
                || !Objects.equals(context.operatorId(), operatorId)
                || roles == null
                || !roles.contains("ROLE-001")
                || !roleEligibility.hasActiveRole(
                        context.tenantId(), context.communityId(), context.operatorId(), "ROLE-001")) {
            throw denied();
        }
        DashboardOperationsResponse operations = operationsService.getOperations(roles);
        DashboardSummaryResponse summary = summaryService.getSummary(roles);
        Metrics metrics =
                new Metrics(
                        summary.pendingWorkItems(),
                        summary.overdueWorkOrders(),
                        summary.pendingApprovals(),
                        summary.activeDisputes(),
                        summary.arrearsSummary() == null ? null : summary.arrearsSummary().count(),
                        summary.arrearsSummary() == null ? null : summary.arrearsSummary().amount());
        boolean available =
                includeActivity && operations.activity().status()
                        == DashboardOperationsResponse.ActivityStatus.AVAILABLE;
        List<ActivityItem> activity =
                available
                        ? operations.activity().items().stream()
                                .limit(MAX_ACTIVITY)
                                .map(item -> new ActivityItem(item.type(), item.occurredAt()))
                                .toList()
                        : List.of();
        return new Result(
                operations.asOf(),
                operations.health().name(),
                metrics,
                includeActivity,
                available,
                activity);
    }

    private static BusinessException denied() {
        return new BusinessException(
                "TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无此查询工具");
    }
}
