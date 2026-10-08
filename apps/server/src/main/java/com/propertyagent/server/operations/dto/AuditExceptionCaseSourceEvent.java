package com.propertyagent.server.operations.dto;

import java.time.Instant;

/** 最小源事件摘要；不含源事件 context、actorName 等字段。 */
public record AuditExceptionCaseSourceEvent(
        Instant occurredAt,
        String businessDomain,
        String action,
        String result
) {}
