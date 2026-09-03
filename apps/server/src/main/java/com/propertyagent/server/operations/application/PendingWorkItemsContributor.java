package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import org.springframework.stereotype.Component;

/**
 * Dashboard 待办指标贡献者（M8-4d）。
 *
 * <p>查询当前操作者可处理的 PENDING 工单数。</p>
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
            long count = workItemRepository.countMyWorkItems(
                    context.tenantId(), context.communityId(),
                    context.allowedDomains(), null,
                    WorkItem.STATUS_PENDING);
            return DashboardMetricResult.success((int) count);
        } catch (Exception ex) {
            return DashboardMetricResult.failure("QUERY_ERROR", ex.getMessage());
        }
    }
}
