package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * 审计事件写入服务实现。
 *
 * <p>只追加，无 update/delete。数据库 trigger 兜底防止误操作。</p>
 */
@Service
public class AuditEventServiceImpl implements AuditEventService {

    private static final Logger log = LoggerFactory.getLogger(AuditEventServiceImpl.class);

    private final AuditEventRepository repository;

    public AuditEventServiceImpl(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public UUID append(UUID tenantId, UUID communityId, String businessDomain,
                       Instant occurredAt, String actorType, UUID actorId, String actorName,
                       UUID subjectActorId, String action, String riskLevel,
                       String objectType, UUID objectId,
                       String fromState, String toState, String result,
                       String reason, String correlationId, String context) {
        AuditEvent event = new AuditEvent();
        event.setId(UUID.randomUUID());
        event.setTenantId(tenantId);
        event.setCommunityId(communityId);
        event.setBusinessDomain(businessDomain);
        event.setOccurredAt(occurredAt != null ? occurredAt : Instant.now());
        event.setActorType(actorType);
        event.setActorId(actorId);
        event.setActorName(actorName);
        event.setSubjectActorId(subjectActorId);
        event.setAction(action);
        event.setRiskLevel(riskLevel);
        event.setObjectType(objectType);
        event.setObjectId(objectId);
        event.setFromState(fromState);
        event.setToState(toState);
        event.setResult(result);
        event.setReason(reason);
        event.setCorrelationId(correlationId);
        event.setContext(context);
        event.setCreatedAt(Instant.now());

        repository.append(event);
        log.debug("审计事件已追加 id={} action={} objectType={}", event.getId(), action, objectType);
        return event.getId();
    }
}
