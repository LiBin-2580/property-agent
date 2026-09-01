package com.propertyagent.server.operations.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 审计事件写入服务实现。
 *
 * <p>M8-1 Review follow-up round 2：
 * <ul>
 *   <li>类型安全 OperationsEvent</li>
 *   <li>event_hash 规范化 SHA-256 + ON CONFLICT 幂等</li>
 *   <li>同 eventId+同 hash → 返回原记录；同 eventId+不同 hash → 抛冲突</li>
 *   <li>context 安全：Jackson UTF-8 字节大小，非 toString()</li>
 *   <li>appendIsolated：REQUIRES_NEW + RLS GUCs</li>
 * </ul></p>
 */
@Service
public class AuditEventServiceImpl implements AuditEventService {

    private static final Logger log = LoggerFactory.getLogger(AuditEventServiceImpl.class);
    private static final int MAX_CONTEXT_BYTES = 16384;

    private final AuditEventRepository repository;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    public AuditEventServiceImpl(AuditEventRepository repository, ObjectMapper objectMapper,
                                  JdbcTemplate jdbcTemplate) {
        this.repository = repository;
        this.objectMapper = objectMapper;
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

    private UUID doAppend(OperationsEvent event) {
        event.validateContext();

        String contextJson = serializeContext(event.context());
        String eventHash = event.computeHash(contextJson);

        AuditEvent entity = toEntity(event, contextJson, eventHash);
        Optional<AuditEvent> result = repository.append(entity, event.communityId());

        if (result.isPresent() && result.get().getId().equals(entity.getId())
                && result.get().getEventHash() != null
                && result.get().getEventHash().equals(eventHash)) {
            // Exact duplicate — same id + same hash
            log.debug("审计事件幂等重放 id={} action={}", entity.getId(), event.action());
        }
        // If result is present but was newly inserted, that's normal success
        // If DuplicateKeyException with different hash, it propagates as AuditIdempotencyConflictException

        return entity.getId();
    }

    private String serializeContext(Map<String, Object> ctx) {
        if (ctx == null || ctx.isEmpty()) {
            return "{}";
        }
        try {
            // 排序 key 确保相同语义产生相同 JSON
            Object sorted = OperationsEvent.sortContextKeys(ctx);
            String json = objectMapper.writeValueAsString(sorted);
            if (json.getBytes(StandardCharsets.UTF_8).length > MAX_CONTEXT_BYTES) {
                throw new IllegalArgumentException("context 超过 16 KiB 限制");
            }
            return json;
        } catch (JacksonException e) {
            throw new IllegalArgumentException("context 序列化失败", e);
        }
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
