package com.propertyagent.server.operations.dto;

import com.propertyagent.server.operations.domain.AuditEvent;

import java.time.Instant;
import java.util.UUID;

/**
 * 审计事件响应 DTO（API Contract AuditEventResponse，M8-5a）。
 *
 * <p>context 只返回脱敏摘要（String），不返回完整 JSONB。</p>
 */
public record AuditEventResponse(
        UUID id,
        String businessDomain,
        Instant occurredAt,
        String actorType,
        UUID actorId,
        String actorName,
        UUID subjectActorId,
        String action,
        String riskLevel,
        String objectType,
        UUID objectId,
        String fromState,
        String toState,
        String result,
        String reason,
        String correlationId,
        String context,
        Instant createdAt
) {
    public static AuditEventResponse fromEntity(AuditEvent e) {
        return new AuditEventResponse(
                e.getId(),
                e.getBusinessDomain(),
                e.getOccurredAt(),
                e.getActorType(),
                e.getActorId(),
                e.getActorName(),
                e.getSubjectActorId(),
                e.getAction(),
                e.getRiskLevel(),
                e.getObjectType(),
                e.getObjectId(),
                e.getFromState(),
                e.getToState(),
                e.getResult(),
                e.getReason(),
                e.getCorrelationId(),
                e.getContext(), // JSONB 脱敏摘要
                e.getCreatedAt()
        );
    }
}
