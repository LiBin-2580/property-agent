package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.collection.domain.CollectionReminder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class CollectionReminderRepositoryImpl implements CollectionReminderRepository {

    private final CollectionReminderMapper mapper;
    private final JdbcTemplate jdbc;

    public CollectionReminderRepositoryImpl(CollectionReminderMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    @Override
    public Optional<CollectionReminder> findById(UUID tenantId, UUID id) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                        .eq(CollectionReminder::getTenantId, tenantId)
                        .eq(CollectionReminder::getId, id)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<CollectionReminder> findByTaskId(UUID tenantId, UUID taskId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                .eq(CollectionReminder::getTenantId, tenantId)
                .eq(CollectionReminder::getTaskId, taskId)
                .orderByAsc(CollectionReminder::getStage));
    }

    @Override
    public Optional<CollectionReminder> findByTaskIdAndStage(UUID tenantId, UUID taskId, int stage) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                        .eq(CollectionReminder::getTenantId, tenantId)
                        .eq(CollectionReminder::getTaskId, taskId)
                        .eq(CollectionReminder::getStage, stage)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public void insert(CollectionReminder reminder) {
        mapper.insert(reminder);
    }

    @Override
    public int update(CollectionReminder reminder) {
        return mapper.updateById(reminder);
    }

    @Override
    public Optional<CollectionReminder> findByBusinessKey(UUID tenantId, String businessKey) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                        .eq(CollectionReminder::getTenantId, tenantId)
                        .eq(CollectionReminder::getBusinessKey, businessKey)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public int claimForSending(UUID tenantId, UUID reminderId) {
        return jdbc.update(
                "UPDATE collection_reminder SET status='SENDING', updated_at=NOW() "
                        + "WHERE id=? AND tenant_id=? AND status IN ('PENDING','RETRY')",
                reminderId, tenantId);
    }

    @Override
    public int completeSending(UUID tenantId, UUID reminderId, String targetStatus,
                                Instant sentAt, String skipReason) {
        return jdbc.update(
                "UPDATE collection_reminder SET status=?, sent_at=?, skip_reason=?, updated_at=NOW() "
                        + "WHERE id=? AND tenant_id=? AND status='SENDING'",
                targetStatus,
                sentAt != null ? java.sql.Timestamp.from(sentAt) : null,
                skipReason, reminderId, tenantId);
    }
}
