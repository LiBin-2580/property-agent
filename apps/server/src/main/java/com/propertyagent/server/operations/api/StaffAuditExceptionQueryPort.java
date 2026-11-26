package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 审计异常处置只读查询端口（面向 agentbridge 等模块，遵循 Spring Modulith 模块暴露规范）。
 * 仅提供白名单只读查询，不暴露写接口、内部实体或仓储；源事件为 SECURITY 域的异常件一律排除。
 */
public interface StaffAuditExceptionQueryPort {

    record Item(
            UUID caseId,
            String status,
            String assigneeState,
            Instant sourceOccurredAt,
            String sourceBusinessDomain,
            String sourceAction,
            String sourceResult,
            String resolution,
            Instant createdAt,
            Instant updatedAt) {}

    record Result(
            long total,
            List<Item> items) {}

    Result queryCasesForTool(
            Set<String> roles,
            UUID operatorId,
            String status,
            String assignment,
            long offset,
            int limit);
}
