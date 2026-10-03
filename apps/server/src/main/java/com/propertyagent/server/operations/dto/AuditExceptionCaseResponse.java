package com.propertyagent.server.operations.dto;

import java.time.Instant;
import java.util.UUID;

/** 审计异常 Case 详情；resolution/reason/closedBy/closedAt 仅 CLOSED 有值。 */
public record AuditExceptionCaseResponse(
        UUID id,
        UUID sourceAuditEventId,
        AuditExceptionCaseSourceEvent sourceEvent,
        String status,
        UUID assigneeActorId,
        UUID createdByActorId,
        String resolution,
        String reason,
        UUID closedByActorId,
        Instant closedAt,
        Instant createdAt,
        Instant updatedAt,
        long version
) {}
