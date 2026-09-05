package com.propertyagent.server.operations.dto;

import java.util.List;

/**
 * Dashboard 摘要响应（API Contract DashboardSummary，M8-4d）。
 *
 * <p>nullable 字段表示查询失败（非 0）。
 * unavailableMetrics 列出失败指标明细。</p>
 */
public record DashboardSummaryResponse(
        Integer pendingWorkItems,
        Integer overdueWorkOrders,
        Integer pendingApprovals,
        Integer activeDisputes,
        List<PausedAgent> pausedAgents,
        ArrearsSummary arrearsSummary,
        List<UnavailableMetric> unavailableMetrics
) {
    public record PausedAgent(String scopeName, String reason) {}
    public record ArrearsSummary(int count, String amount) {}
    public record UnavailableMetric(String metric, String code, String message) {}
}
