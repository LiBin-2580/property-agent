package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 运营审计事件只读查询端口（面向 agentbridge 等模块，遵循 Spring Modulith 模块暴露规范）。
 * 仅提供白名单只读查询，不暴露写接口、内部实体或仓储。
 */
public interface StaffAuditQueryPort {

    record Item(
            Instant occurredAt,
            String businessDomain,
            String action,
            String result) {}

    record Result(
            long total,
            List<Item> items) {}

    Result queryAuditForTool(
            Set<String> roles,
            UUID operatorId,
            String businessDomain,
            String result,
            Instant from,
            Instant to,
            long offset,
            int limit);
}
