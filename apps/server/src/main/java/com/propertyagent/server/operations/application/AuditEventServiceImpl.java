package com.propertyagent.server.operations.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * 审计事件写入服务实现。
 *
 * <p>M8-1 Review follow-up：类型安全 OperationsEvent、idempotent insert、
 * appendIsolated（REQUIRES_NEW 通过 self-invoke proxy 保证）。</p>
 */
@Service
public class AuditEventServiceImpl implements AuditEventService {

    private static final Logger log = LoggerFactory.getLogger(AuditEventServiceImpl.class);
    private static final int MAX_CONTEXT_BYTES = 16384;

    private final AuditEventRepository repository;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    /** ApplicationContext 用于延迟获取自身代理（避免循环依赖）。 */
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
        // 延迟获取自身代理，确保 REQUIRES_NEW 生效（禁止 self invocation）
        AuditEventServiceImpl proxy = applicationContext.getBean(AuditEventServiceImpl.class);
        return proxy.doAppendIsolated(event);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID doAppendIsolated(OperationsEvent event) {
        // 在 REQUIRES_NEW 事务内设置 RLS GUCs（TenantSqlInterceptor 不会自动设置新事务的 GUCs）
        jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                String.class, event.tenantId().toString());
        jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                String.class, event.communityId().toString());
        return doAppend(event);
    }

    private UUID doAppend(OperationsEvent event) {
        event.validateContext();

        AuditEvent entity = toEntity(event);
        try {
            repository.append(entity);
            log.debug("审计事件已追加 id={} action={} objectType={}",
                    entity.getId(), event.action(), event.objectType());
        } catch (DuplicateKeyException e) {
            // 幂等重放：同一 eventId 已存在，静默返回
            log.debug("审计事件幂等重放 id={} action={}", entity.getId(), event.action());
        }
        return entity.getId();
    }

    private AuditEvent toEntity(OperationsEvent event) {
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
        entity.setCreatedAt(Instant.now());

        // context: null → '{}'::jsonb, otherwise serialize Map
        Map<String, Object> ctx = event.context();
        if (ctx == null || ctx.isEmpty()) {
            entity.setContext("{}");
        } else {
            try {
                String json = objectMapper.writeValueAsString(ctx);
                if (json.getBytes(StandardCharsets.UTF_8).length > MAX_CONTEXT_BYTES) {
                    throw new IllegalArgumentException("context 超过 16 KiB 限制");
                }
                entity.setContext(json);
            } catch (JacksonException e) {
                throw new IllegalArgumentException("context 序列化失败", e);
            }
        }
        return entity;
    }
}
