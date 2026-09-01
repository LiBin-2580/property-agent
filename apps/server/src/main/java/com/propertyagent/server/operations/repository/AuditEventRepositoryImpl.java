package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.springframework.dao.DuplicateKeyException;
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
     * 原子 insert：使用 SAVEPOINT 防止 DuplicateKeyException 中止外层事务。
     * 返回 empty 表示精确幂等重放（同 eventId+同 hash）。
     */
    @Override
    public Optional<AuditEvent> append(AuditEvent event, UUID communityId) {
        try {
            Connection conn = DataSourceUtils.getConnection(dataSource);
            Savepoint sp = conn.setSavepoint("audit_insert");
            try {
                mapper.insert(event);
                conn.releaseSavepoint(sp);
                return Optional.of(event);
            } catch (DuplicateKeyException e) {
                // Roll back to savepoint (not the whole transaction)
                conn.rollback(sp);
                // Transaction is valid again after savepoint rollback
                Optional<AuditEvent> existing = findById(event.getTenantId(), event.getId());
                if (existing.isPresent() && event.getEventHash() != null
                        && event.getEventHash().equals(existing.get().getEventHash())) {
                    return Optional.empty(); // exact idempotent replay
                }
                throw new AuditIdempotencyConflictException(
                        "eventId " + event.getId() + " 已存在但 event_hash 不同（冲突重放）");
            } finally {
                DataSourceUtils.releaseConnection(conn, dataSource);
            }
        } catch (SQLException ex) {
            throw new RuntimeException("Savepoint 操作失败", ex);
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
