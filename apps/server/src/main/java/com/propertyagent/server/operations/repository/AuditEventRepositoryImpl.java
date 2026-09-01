package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AuditEventRepositoryImpl implements AuditEventRepository {

    private final AuditEventMapper mapper;

    public AuditEventRepositoryImpl(AuditEventMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<AuditEvent> append(AuditEvent event) {
        // Check-first to avoid PostgreSQL aborted-transaction state on DuplicateKeyException
        Optional<AuditEvent> existing = findById(event.getTenantId(), event.getId());
        if (existing.isPresent()) {
            if (event.getEventHash() != null
                    && event.getEventHash().equals(existing.get().getEventHash())) {
                // Same id + same hash → exact idempotent replay
                return Optional.empty();
            }
            // Same id + different hash → conflict
            throw new AuditIdempotencyConflictException(
                    "eventId " + event.getId() + " 已存在但 event_hash 不同（冲突重放）");
        }
        mapper.insert(event);
        return Optional.of(event);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuditEvent> findById(UUID tenantId, UUID id) {
        return mapper.selectList(new LambdaQueryWrapper<AuditEvent>()
                        .eq(AuditEvent::getTenantId, tenantId)
                        .eq(AuditEvent::getId, id)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                                  String actorId, String action, String objectType, UUID objectId,
                                  String result, String riskLevel, String correlationId,
                                  long offset, int limit) {
        LambdaQueryWrapper<AuditEvent> w = new LambdaQueryWrapper<AuditEvent>()
                .eq(AuditEvent::getTenantId, tenantId);
        if (businessDomain != null) w = w.eq(AuditEvent::getBusinessDomain, businessDomain);
        if (actorType != null) w = w.eq(AuditEvent::getActorType, actorType);
        if (actorId != null) w = w.eq(AuditEvent::getActorId, actorId);
        if (action != null) w = w.eq(AuditEvent::getAction, action);
        if (objectType != null) w = w.eq(AuditEvent::getObjectType, objectType);
        if (objectId != null) w = w.eq(AuditEvent::getObjectId, objectId);
        if (result != null) w = w.eq(AuditEvent::getResult, result);
        if (riskLevel != null) w = w.eq(AuditEvent::getRiskLevel, riskLevel);
        if (correlationId != null) w = w.eq(AuditEvent::getCorrelationId, correlationId);
        return mapper.selectList(w.orderByDesc(AuditEvent::getOccurredAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long count(UUID tenantId, String businessDomain, String actorType,
                      String actorId, String action, String objectType, UUID objectId,
                      String result, String riskLevel, String correlationId) {
        LambdaQueryWrapper<AuditEvent> w = new LambdaQueryWrapper<AuditEvent>()
                .eq(AuditEvent::getTenantId, tenantId);
        if (businessDomain != null) w = w.eq(AuditEvent::getBusinessDomain, businessDomain);
        if (actorType != null) w = w.eq(AuditEvent::getActorType, actorType);
        if (actorId != null) w = w.eq(AuditEvent::getActorId, actorId);
        if (action != null) w = w.eq(AuditEvent::getAction, action);
        if (objectType != null) w = w.eq(AuditEvent::getObjectType, objectType);
        if (objectId != null) w = w.eq(AuditEvent::getObjectId, objectId);
        if (result != null) w = w.eq(AuditEvent::getResult, result);
        if (riskLevel != null) w = w.eq(AuditEvent::getRiskLevel, riskLevel);
        if (correlationId != null) w = w.eq(AuditEvent::getCorrelationId, correlationId);
        return mapper.selectCount(w);
    }
}
