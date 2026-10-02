package com.propertyagent.server.operations.dto;

import java.time.Instant;
import java.util.List;

/** 审计趋势与疑似异常登录账号统计响应，不包含账号身份明细。 */
public record AuditEventStatisticsResponse(
        Instant asOf,
        String timezone,
        List<MonthlyEventCount> monthlyEventCounts,
        long suspectedAnomalyAccountCount,
        Instant anomalyWindowStart
) {

    public record MonthlyEventCount(String month, long eventCount, boolean currentMonth) {
    }
}
