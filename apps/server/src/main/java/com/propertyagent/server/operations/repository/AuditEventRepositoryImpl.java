package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class AuditEventRepositoryImpl implements AuditEventRepository {

    private final AuditEventMapper mapper;

    public AuditEventRepositoryImpl(AuditEventMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<AuditEvent> append(AuditEvent event, UUID communityId) {
        int rows = mapper.insertOnConflictDoNothing(event);
        if (rows == 1) {
            return Optional.of(event);
        }
        Optional<AuditEvent> existing = findById(event.getTenantId(), event.getId());
        if (existing.isEmpty()) {
            throw new IllegalStateException(
                    "audit_event 主键 " + event.getId() + " 已存在但查询不可见（RLS 或并发状态异常）");
        }
        if (event.getEventHash() != null
                && event.getEventHash().equals(existing.get().getEventHash())) {
            return Optional.empty();
        }
        throw new AuditIdempotencyConflictException(
                "eventId " + event.getId() + " 已存在但 event_hash 不同（冲突重放）");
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
    public List<AuditEventMonthlyCountRow> countMonthlyEvents(UUID tenantId, UUID communityId,
                                                              Instant from, Instant to) {
        return mapper.countMonthlyEvents(tenantId, communityId, from, to);
    }

    @Override
    @Transactional(readOnly = true)
    public long countSuspectedAnomalyAccounts(UUID tenantId, UUID communityId, Instant from, Instant to) {
        return mapper.countSuspectedAnomalyAccounts(tenantId, communityId, from, to);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DashboardActivityRow> selectDashboardActivity(UUID tenantId, UUID communityId,
                                                             List<DomainPredicate> domainPredicates,
                                                             Instant from, Instant asOf) {
        return mapper.selectDashboardActivity(tenantId, communityId, domainPredicates, from, asOf);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEvent> selectExportRows(UUID tenantId, UUID communityId, Instant from, Instant to,
                                             String businessDomain, String objectType, UUID objectId,
                                             String actorType, UUID actorId, String action, String riskLevel,
                                             String result, String correlationId) {
        return mapper.selectExportRows(tenantId, communityId, from, to, businessDomain, objectType,
                objectId, actorType, actorId, action, riskLevel, result, correlationId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                                  String actorId, String action, String objectType, UUID objectId,
                                  String result, String riskLevel, String correlationId,
                                  long offset, int limit) {
        return list(tenantId, businessDomain, actorType, actorId, action, objectType, objectId,
                result, riskLevel, correlationId, null, null, offset, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(UUID tenantId, String businessDomain, String actorType,
                      String actorId, String action, String objectType, UUID objectId,
                      String result, String riskLevel, String correlationId) {
        return count(tenantId, businessDomain, actorType, actorId, action, objectType, objectId,
                result, riskLevel, correlationId, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                                  String actorId, String action, String objectType, UUID objectId,
                                  String result, String riskLevel, String correlationId,
                                  Instant from, Instant to,
                                  long offset, int limit) {
        LambdaQueryWrapper<AuditEvent> w = buildFilter(tenantId, businessDomain, actorType,
                actorId, action, objectType, objectId, result, riskLevel, correlationId, from, to);
        w.orderByDesc(AuditEvent::getOccurredAt).orderByDesc(AuditEvent::getId);
        w.last("LIMIT " + limit + " OFFSET " + offset);
        return mapper.selectList(w);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(UUID tenantId, String businessDomain, String actorType,
                      String actorId, String action, String objectType, UUID objectId,
                      String result, String riskLevel, String correlationId,
                      Instant from, Instant to) {
        LambdaQueryWrapper<AuditEvent> w = buildFilter(tenantId, businessDomain, actorType,
                actorId, action, objectType, objectId, result, riskLevel, correlationId, from, to);
        return mapper.selectCount(w);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEvent> list(UUID tenantId, String businessDomain, Set<String> allowedDomains,
                                  String actorType, String actorId, String action, String objectType, UUID objectId,
                                  String result, String riskLevel, String correlationId,
                                  Instant from, Instant to,
                                  long offset, int limit) {
        LambdaQueryWrapper<AuditEvent> w = buildFilterWithDomains(tenantId, businessDomain, allowedDomains,
                actorType, actorId, action, objectType, objectId, result, riskLevel, correlationId, from, to);
        w.orderByDesc(AuditEvent::getOccurredAt).orderByDesc(AuditEvent::getId);
        w.last("LIMIT " + limit + " OFFSET " + offset);
        return mapper.selectList(w);
    }

    @Override
    @Transactional(readOnly = true)
    public long count(UUID tenantId, String businessDomain, Set<String> allowedDomains,
                      String actorType, String actorId, String action, String objectType, UUID objectId,
                      String result, String riskLevel, String correlationId,
                      Instant from, Instant to) {
        LambdaQueryWrapper<AuditEvent> w = buildFilterWithDomains(tenantId, businessDomain, allowedDomains,
                actorType, actorId, action, objectType, objectId, result, riskLevel, correlationId, from, to);
        return mapper.selectCount(w);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEvent> listByDomainPredicates(UUID tenantId, List<AuditEventRepository.DomainPredicate> domainPredicates,
                                                    String actorType, UUID globalActorId,
                                                    String action, String objectType,
                                                    UUID objectId, String result, String riskLevel,
                                                    String correlationId, Instant from, Instant to,
                                                    long offset, int limit) {
        return mapper.selectByDomainPredicates(tenantId, domainPredicates, actorType, globalActorId,
                action, objectType, objectId, result, riskLevel, correlationId, from, to, offset, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public long countByDomainPredicates(UUID tenantId, List<AuditEventRepository.DomainPredicate> domainPredicates,
                                         String actorType, UUID globalActorId,
                                         String action, String objectType,
                                         UUID objectId, String result, String riskLevel,
                                         String correlationId, Instant from, Instant to) {
        return mapper.countByDomainPredicates(tenantId, domainPredicates, actorType, globalActorId,
                action, objectType, objectId, result, riskLevel, correlationId, from, to);
    }

    private LambdaQueryWrapper<AuditEvent> buildFilter(
            UUID tenantId, String businessDomain, String actorType,
            String actorId, String action, String objectType, UUID objectId,
            String result, String riskLevel, String correlationId,
            Instant from, Instant to) {
        LambdaQueryWrapper<AuditEvent> w = new LambdaQueryWrapper<AuditEvent>()
                .eq(AuditEvent::getTenantId, tenantId);
        if (businessDomain != null) w = w.eq(AuditEvent::getBusinessDomain, businessDomain);
        if (actorType != null) w = w.eq(AuditEvent::getActorType, actorType);
        if (actorId != null) {
            try {
                w = w.eq(AuditEvent::getActorId, UUID.fromString(actorId));
            } catch (IllegalArgumentException ignored) {
                w = w.eq(AuditEvent::getActorId, actorId);
            }
        }
        if (action != null) w = w.eq(AuditEvent::getAction, action);
        if (objectType != null) w = w.eq(AuditEvent::getObjectType, objectType);
        if (objectId != null) w = w.eq(AuditEvent::getObjectId, objectId);
        if (result != null) w = w.eq(AuditEvent::getResult, result);
        if (riskLevel != null) w = w.eq(AuditEvent::getRiskLevel, riskLevel);
        if (correlationId != null) w = w.eq(AuditEvent::getCorrelationId, correlationId);
        if (from != null) w = w.ge(AuditEvent::getOccurredAt, from);
        if (to != null) w = w.le(AuditEvent::getOccurredAt, to);
        return w;
    }

    private LambdaQueryWrapper<AuditEvent> buildFilterWithDomains(
            UUID tenantId, String businessDomain, Set<String> allowedDomains,
            String actorType, String actorId, String action, String objectType, UUID objectId,
            String result, String riskLevel, String correlationId,
            Instant from, Instant to) {
        LambdaQueryWrapper<AuditEvent> w = new LambdaQueryWrapper<AuditEvent>()
                .eq(AuditEvent::getTenantId, tenantId);
        if (businessDomain != null) {
            w = w.eq(AuditEvent::getBusinessDomain, businessDomain);
        } else if (allowedDomains != null && !allowedDomains.isEmpty()) {
            w = w.in(AuditEvent::getBusinessDomain, allowedDomains);
        }
        if (actorType != null) w = w.eq(AuditEvent::getActorType, actorType);
        if (actorId != null) {
            try {
                w = w.eq(AuditEvent::getActorId, UUID.fromString(actorId));
            } catch (IllegalArgumentException ignored) {
                w = w.eq(AuditEvent::getActorId, actorId);
            }
        }
        if (action != null) w = w.eq(AuditEvent::getAction, action);
        if (objectType != null) w = w.eq(AuditEvent::getObjectType, objectType);
        if (objectId != null) w = w.eq(AuditEvent::getObjectId, objectId);
        if (result != null) w = w.eq(AuditEvent::getResult, result);
        if (riskLevel != null) w = w.eq(AuditEvent::getRiskLevel, riskLevel);
        if (correlationId != null) w = w.eq(AuditEvent::getCorrelationId, correlationId);
        if (from != null) w = w.ge(AuditEvent::getOccurredAt, from);
        if (to != null) w = w.le(AuditEvent::getOccurredAt, to);
        return w;
    }
}
