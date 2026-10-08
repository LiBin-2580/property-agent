package com.propertyagent.server.identity.dto;

import java.time.Instant;

/** 业主账号本周创建统计汇总，不含账号明细。 */
public record OwnerAccountStatisticsResponse(
        Instant asOf,
        Instant weekStart,
        long thisWeekCreatedCount) {
}
