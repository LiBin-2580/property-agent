package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;

/**
 * Dashboard 待办指标贡献者（M8-4d）。
 *
 * <p>查询当前操作者可处理的 PENDING 工单数。
 * ROLE-004 用户只能看到分配给自己的 WORK_ORDER 待办。</p>
 */
@Component
public class PendingWorkItemsContributor implements DashboardMetricContributor {

    private final WorkItemRepository workItemRepository;

    public PendingWorkItemsContributor(WorkItemRepository workItemRepository) {
        this.workItemRepository = workItemRepository;
    }

    @Override
    public String metricKey() {
        return "pendingWorkItems";
    }

    @Override
    public DashboardMetricResult contribute(DashboardContext context) {
        try {
            boolean hasRole004 = context.roles().contains("ROLE-004");
            boolean isFullAccess = context.allowedDomains() == null; // ROLE-001

            if (isFullAccess) {
                long count = workItemRepository.countMyWorkItems(
                        context.tenantId(), context.communityId(),
                        null, null, WorkItem.STATUS_PENDING);
                return DashboardMetricResult.success((int) count);
            }

            // 非 WORK_ORDER 域
            Set<String> nonWorkOrderDomains = new HashSet<>();
            for (String domain : context.allowedDomains()) {
                if (!AuditEventService.DOMAIN_WORK_ORDER.equals(domain)) {
                    nonWorkOrderDomains.add(domain);
                }
            }

            long total = 0;
            if (!nonWorkOrderDomains.isEmpty()) {
                total += workItemRepository.countMyWorkItems(
                        context.tenantId(), context.communityId(),
                        nonWorkOrderDomains, null, WorkItem.STATUS_PENDING);
            }

            // WORK_ORDER 域：ROLE-004 用户只能看到分配给自己的
            if (hasRole004) {
                Set<String> workOrderDomain = Set.of(AuditEventService.DOMAIN_WORK_ORDER);
                total += workItemRepository.countMyWorkItems(
                        context.tenantId(), context.communityId(),
                        workOrderDomain, context.operatorId(), WorkItem.STATUS_PENDING);
            }

            return DashboardMetricResult.success((int) total);
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
