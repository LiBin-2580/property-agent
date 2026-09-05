package com.propertyagent.server.operations.dto;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.operations.domain.AuditEvent;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * 审计事件响应 DTO（API Contract AuditEventResponse，M8-5a）。
 *
 * <p>context 返回 JSONB 对象（Map），符合 OpenAPI type: [object, "null"]。</p>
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
        Map<String, Object> context,
        Instant createdAt
) {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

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
                parseContext(e.getContext()),
                e.getCreatedAt()
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseContext(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            Object parsed = MAPPER.readValue(json, MAP_TYPE);
            if (parsed instanceof Map) {
                return (Map<String, Object>) parsed;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }
}
