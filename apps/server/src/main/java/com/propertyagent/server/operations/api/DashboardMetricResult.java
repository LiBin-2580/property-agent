package com.propertyagent.server.operations.api;

/**
 * Dashboard 指标结果（M8-4d）。
 *
 * @param value   指标值（Integer/Long/String/List/Object，或 null 表示不可用）
 * @param error   错误信息（null 表示成功）
 * @param code    错误码（null 表示成功）
 */
public record DashboardMetricResult(
        Object value,
        String code,
        String error
) {
    public static DashboardMetricResult success(Object value) {
        return new DashboardMetricResult(value, null, null);
    }

    public static DashboardMetricResult failure(String code, String error) {
        return new DashboardMetricResult(null, code, error);
    }

    public boolean isSuccess() {
        return error == null;
    }
}
