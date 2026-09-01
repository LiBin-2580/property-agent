package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import javax.sql.DataSource;

@Repository
public class AuditEventRepositoryImpl implements AuditEventRepository {

    private final AuditEventMapper mapper;
    private final DataSource dataSource;

    public AuditEventRepositoryImpl(AuditEventMapper mapper, JdbcTemplate jdbc, DataSource dataSource) {
        this.mapper = mapper;
        this.dataSource = dataSource;
    }

    /**
     * 原子插入：mapper.insertOnConflictDoNothing 在 SAVEPOINT 保护下执行。
     * 返回 1 → 新增成功。
     * 返回 0 → SAVEPOINT 已回滚，事务仍有效，查询已有记录比较 hash。
     * hash 相同 → 幂等重放；hash 不同 → AuditIdempotencyConflictException。
     */
    @Override
    public Optional<AuditEvent> append(AuditEvent event, UUID communityId) {
        Connection conn = DataSourceUtils.getConnection(dataSource);
        Savepoint sp;
        try {
            sp = conn.setSavepoint("audit_insert");
        } catch (SQLException ex) {
            throw new RuntimeException("无法创建 savepoint", ex);
        }
        try {
            int rows = mapper.insertOnConflictDoNothing(event);
            try { conn.releaseSavepoint(sp); } catch (SQLException ignored) {}
            if (rows == 1) {
                return Optional.of(event);
            }
            // rows == 0 but no error → exact duplicate by primary key
            Optional<AuditEvent> existing = findById(event.getTenantId(), event.getId());
            if (existing.isPresent() && event.getEventHash() != null
                    && event.getEventHash().equals(existing.get().getEventHash())) {
                return Optional.empty();
            }
            throw new AuditIdempotencyConflictException(
                    "eventId " + event.getId() + " 已存在但 event_hash 不同（冲突重放）");
        } catch (RuntimeException ex) {
            // Roll back to savepoint so the outer transaction remains valid
            try { conn.rollback(sp); } catch (SQLException ignored) {}
            // Re-check: maybe the row was inserted by a concurrent transaction
            Optional<AuditEvent> existing = findById(event.getTenantId(), event.getId());
            if (existing.isPresent() && event.getEventHash() != null
                    && event.getEventHash().equals(existing.get().getEventHash())) {
                return Optional.empty();
            }
            if (existing.isPresent()) {
                throw new AuditIdempotencyConflictException(
                        "eventId " + event.getId() + " 已存在但 event_hash 不同（冲突重放）");
            }
            throw ex;
        }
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
