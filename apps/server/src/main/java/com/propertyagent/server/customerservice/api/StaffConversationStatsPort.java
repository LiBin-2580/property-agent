package com.propertyagent.server.customerservice.api;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/**
 * 客服会话统计只读端口（面向 agentbridge 工作对话）。
 * 仅返回聚合统计，不含会话正文、业主/房号、会话标识或最后消息预览。
 */
public interface StaffConversationStatsPort {

    record Result(
            LocalDate statDate,
            String timeZone,
            long totalCount,
            long openCount,
            long humanTakeoverCount,
            long resolvedCount,
            long unansweredCount,
            Double firstResponseMedianSeconds,
            long firstResponseSampleCount,
            Map<String, Long> sourceCounts) {}

    Result queryConversationOverview(
            Set<String> roles, LocalDate statDate, String status, String controlState);
}
