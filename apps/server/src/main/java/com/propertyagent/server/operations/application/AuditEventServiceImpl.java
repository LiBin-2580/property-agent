package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 审计事件写入服务实现。
 *
 * <p>M8-1a follow-up：
 * <ul>
 *   <li>AuditEventCanonicalizer 一次生成 canonicalContextJson + eventHash</li>
 *   <li>存储 JSON 与 hash 使用同一份规范化结果</li>
 *   <li>appendIsolated：REQUIRES_NEW + RLS GUCs</li>
 * </ul></p>
 */
@Service
public class AuditEventServiceImpl implements AuditEventService {

    private static final Logger log = LoggerFactory.getLogger(AuditEventServiceImpl.class);

    private final AuditEventRepository repository;
    private final AuditEventCanonicalizer canonicalizer;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    public AuditEventServiceImpl(AuditEventRepository repository,
                                  AuditEventCanonicalizer canonicalizer,
                                  JdbcTemplate jdbcTemplate) {
        this.repository = repository;
        this.canonicalizer = canonicalizer;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public UUID append(OperationsEvent event) {
        return doAppend(event);
    }

    @Override
    public UUID appendIsolated(OperationsEvent event) {
        AuditEventServiceImpl proxy = applicationContext.getBean(AuditEventServiceImpl.class);
        return proxy.doAppendIsolated(event);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID doAppendIsolated(OperationsEvent event) {
        jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                String.class, event.tenantId().toString());
        jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                String.class, event.communityId().toString());
        return doAppend(event);
    }

    @Override
    @Transactional(readOnly = true)
    public long countRecentByAction(UUID tenantId, UUID communityId, String action, Instant since) {
        jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                String.class, tenantId.toString());
        jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                String.class, communityId.toString());
        Long count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_event
                 WHERE tenant_id = ? AND community_id = ?
                   AND action = ? AND occurred_at >= ?
                """, Long.class, tenantId, communityId, action, java.sql.Timestamp.from(since));
        return count == null ? 0L : count;
    }

    private UUID doAppend(OperationsEvent event) {
        event.validateContext();

        // 一次规范化：canonicalContextJson 和 eventHash 来自同一份结果
        AuditEventCanonicalizer.CanonicalAuditData canonical = canonicalizer.canonicalize(event);

        AuditEvent entity = toEntity(event, canonical.canonicalContextJson(), canonical.eventHash());
        Optional<AuditEvent> result = repository.append(entity, event.communityId());

        if (result.isPresent()) {
            log.debug("审计事件已写入 id={} action={}", entity.getId(), event.action());
        } else {
            log.debug("审计事件幂等重放 id={} action={}", entity.getId(), event.action());
        }

        return entity.getId();
    }

    private AuditEvent toEntity(OperationsEvent event, String contextJson, String eventHash) {
        AuditEvent entity = new AuditEvent();
        entity.setId(event.eventId());
        entity.setTenantId(event.tenantId());
        entity.setCommunityId(event.communityId());
        entity.setBusinessDomain(event.businessDomain());
        entity.setOccurredAt(event.occurredAt() != null ? event.occurredAt() : Instant.now());
        entity.setActorType(event.actorType());
        entity.setActorId(event.actorId());
        entity.setActorName(event.actorName());
        entity.setSubjectActorId(event.subjectActorId());
        entity.setAction(event.action());
        entity.setRiskLevel(event.riskLevel());
        entity.setObjectType(event.objectType());
        entity.setObjectId(event.objectId());
        entity.setFromState(event.fromState());
        entity.setToState(event.toState());
        entity.setResult(event.result());
        entity.setReason(event.reason());
        entity.setCorrelationId(event.correlationId());
        entity.setContext(contextJson);
        entity.setEventHash(eventHash);
        entity.setCreatedAt(Instant.now());
        return entity;
    }
}
