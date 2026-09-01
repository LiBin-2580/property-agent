package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AuditEventRepositoryImpl implements AuditEventRepository {

    private final AuditEventMapper mapper;

    public AuditEventRepositoryImpl(AuditEventMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
    }

    /**
     * 原子插入：mapper.insertOnConflictDoNothing 在当前 Spring 事务中执行。
     *
     * <p>rows==1 → 新增成功。
     * rows==0 → 按 tenantId+eventId 查询已有记录比较 event_hash。
     *   hash 相同 → 幂等重放。
     *   hash 不同 → AuditIdempotencyConflictException。
     *   查询不到 → IllegalStateException（不应发生，主键已存在但 RLS 不可见）。</p>
     *
     * <p>禁止 SAVEPOINT、check-first、独立 DataSource 连接。</p>
     */
    @Override
    public Optional<AuditEvent> append(AuditEvent event, UUID communityId) {
        int rows = mapper.insertOnConflictDoNothing(event);
        if (rows == 1) {
            return Optional.of(event);
        }
        // rows == 0: 主键已存在。查询已有记录比较 hash。
        Optional<AuditEvent> existing = findById(event.getTenantId(), event.getId());
        if (existing.isEmpty()) {
            throw new IllegalStateException(
                    "audit_event 主键 " + event.getId() + " 已存在但查询不可见（RLS 或并发状态异常）");
        }
        if (event.getEventHash() != null
                && event.getEventHash().equals(existing.get().getEventHash())) {
            return Optional.empty(); // exact idempotent replay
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
