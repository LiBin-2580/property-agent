package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 运营看板只读端口（面向 agentbridge 工作对话，遵循 Spring Modulith 模块暴露规范）。
 *
 * <p>仅 ROLE-001 可用；只返回聚合指标与可选的动态类型/时间，不返回暂停 Agent 范围或原因、
 * 不可用指标原文、任务或工单 ID、人员信息。</p>
 */
public interface StaffDashboardQueryPort {

    record Metrics(
            Integer pendingWorkItems,
            Integer overdueWorkOrders,
            Integer pendingApprovals,
            Integer activeDisputes,
            Integer arrearsBillCount,
            String arrearsAmount) {}

    record ActivityItem(String type, Instant occurredAt) {}

    record Result(
            Instant asOf,
            String health,
            Metrics metrics,
            boolean includeActivity,
            boolean activityAvailable,
            List<ActivityItem> activity) {}

    Result queryOverview(Set<String> roles, UUID operatorId, boolean includeActivity);
}
