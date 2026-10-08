package com.propertyagent.server.operations.dto;

import java.time.Instant;
import java.util.UUID;

/** 审计异常 Case 队列项；不含当前原因与源事件 context。 */
public record AuditExceptionCaseListItem(
        UUID id,
        UUID sourceAuditEventId,
        AuditExceptionCaseSourceEvent sourceEvent,
        String status,
        UUID assigneeActorId,
        Instant createdAt,
        Instant updatedAt,
        long version
) {}
