package com.propertyagent.server.operations.api;

/**
 * Dashboard 指标贡献者 SPI（M8-4d）。
 *
 * <p>各模块通过此接口为 Dashboard 提供一个指标。
 * 贡献者失败不影响其他指标；失败指标写入 unavailableMetrics。</p>
 */
public interface DashboardMetricContributor {

    /**
     * 指标键名（如 pendingWorkItems、overdueWorkOrders）。
     */
    String metricKey();

    /**
     * 当前账号是否可读取该指标。用于区分权限占位值和实际查询结果。
     */
    default boolean isApplicable(DashboardContext context) {
        return true;
    }

    /**
     * 贡献指标值。
     *
     * @param context 查询上下文（Tenant/Community/Operator/Roles）
     * @return 指标结果（成功或失败）
     */
    DashboardMetricResult contribute(DashboardContext context);
}
