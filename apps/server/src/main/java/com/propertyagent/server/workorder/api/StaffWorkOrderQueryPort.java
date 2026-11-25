package com.propertyagent.server.workorder.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 工单只读概况端口（面向 agentbridge 工作对话，遵循 Spring Modulith 模块暴露规范）。
 * 仅返回白名单摘要，不暴露业主、房号、描述、维修员身份、附件或时间线。
 */
public interface StaffWorkOrderQueryPort {

    record DailyCreated(LocalDate date, long count) {}

    record Item(
            String workOrderNo,
            String category,
            String status,
            String riskLevel,
            boolean cancelRequested,
            Instant expectedCompletionAt,
            Instant createdAt,
            Instant updatedAt,
            String assignmentState) {}

    record Result(
            long total,
            long overdueCount,
            long incompleteTimeFactCount,
            List<DailyCreated> dailyCreatedTrend,
            List<Item> items) {}

    Result queryWorkOrderOverview(
            Set<String> roles, UUID operatorId, String status, String riskLevel);
}
