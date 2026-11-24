package com.propertyagent.server.approval.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 运营审批只读查询端口（面向 agentbridge 等模块，遵循 Spring Modulith 模块暴露规范）。
 * 仅提供白名单只读查询，不暴露写接口、内部实体或仓储。
 */
public interface StaffApprovalQueryPort {

    record Item(
            UUID approvalRequestId,
            String actionType,
            String status,
            String riskLevel,
            Instant createdAt) {}

    record Result(
            long total,
            List<Item> items) {}

    Result queryApprovalsForTool(
            String status,
            String scope,
            LocalDate createdFrom,
            LocalDate createdTo,
            long offset,
            int limit,
            Set<String> roles,
            UUID operatorId);
}
