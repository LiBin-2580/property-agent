package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.collection.domain.CollectionReminder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Repository
public class CollectionReminderRepositoryImpl implements CollectionReminderRepository {

    private final CollectionReminderMapper mapper;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public CollectionReminderRepositoryImpl(CollectionReminderMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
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
    public ReminderQueryResult queryByTask(UUID tenantId, UUID communityId, UUID taskId, String status,
                                           Instant createdFrom, Instant createdUntil, long offset, int limit) {
        StringBuilder where = new StringBuilder(" FROM collection_reminder WHERE tenant_id=:tenantId"
                + " AND community_id=:communityId AND collection_task_id=:taskId");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", tenantId).addValue("communityId", communityId)
                .addValue("taskId", taskId);
        if (status != null) {
            where.append(" AND status=:status");
            params.addValue("status", status);
        }
        if (createdFrom != null) {
            where.append(" AND created_at>=:createdFrom");
            params.addValue("createdFrom", java.sql.Timestamp.from(createdFrom));
        }
        if (createdUntil != null) {
            where.append(" AND created_at<:createdUntil");
            params.addValue("createdUntil", java.sql.Timestamp.from(createdUntil));
        }

        var counts = namedJdbc.queryForMap("SELECT count(*) AS total"
                + ", count(*) FILTER (WHERE status='SENT') AS sent_count"
                + ", count(*) FILTER (WHERE status='FAILED') AS failed_count"
                + ", count(*) FILTER (WHERE status='RETRY') AS retry_count" + where, params);
        params.addValue("limit", limit).addValue("offset", offset);
        List<CollectionReminder> items = namedJdbc.query("SELECT *" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset", params,
                (rs, row) -> {
                    CollectionReminder reminder = new CollectionReminder();
                    reminder.setId(rs.getObject("id", UUID.class));
                    reminder.setTenantId(rs.getObject("tenant_id", UUID.class));
                    reminder.setCommunityId(rs.getObject("community_id", UUID.class));
                    reminder.setTaskId(rs.getObject("collection_task_id", UUID.class));
                    reminder.setStage(rs.getInt("stage"));
                    reminder.setTemplateId(rs.getString("template_id"));
                    reminder.setContent(rs.getString("content"));
                    reminder.setStatus(rs.getString("status"));
                    reminder.setChannel(rs.getString("channel"));
                    reminder.setSentAt(rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant());
                    reminder.setSkipReason(rs.getString("skip_reason"));
                    reminder.setCreatedAt(rs.getTimestamp("created_at").toInstant());
                    reminder.setUpdatedAt(rs.getTimestamp("updated_at").toInstant());
                    return reminder;
                });
        return new ReminderQueryResult(((Number) counts.get("total")).longValue(),
                ((Number) counts.get("sent_count")).longValue(),
                ((Number) counts.get("failed_count")).longValue(),
                ((Number) counts.get("retry_count")).longValue(), items);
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
    public Optional<BatchApprovalOrigin> findBatchItemByApprovalId(UUID tenantId, UUID communityId,
            UUID approvalId) {
        return jdbc.query("SELECT batch_id,id FROM collection_reminder_batch_item "
                        + "WHERE tenant_id=? AND community_id=? AND approval_id=?",
                (rs, row) -> new BatchApprovalOrigin(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class)), tenantId, communityId, approvalId)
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

    @Override
    public Optional<CollectionReminder> findByIdForUpdate(UUID tenantId, UUID communityId, UUID taskId, UUID id) {
        return jdbc.query("SELECT * FROM collection_reminder WHERE tenant_id=? AND community_id=? "
                        + "AND collection_task_id=? AND id=? FOR UPDATE",
                (rs, row) -> {
                    CollectionReminder value = new CollectionReminder();
                    value.setId(rs.getObject("id", UUID.class));
                    value.setTenantId(rs.getObject("tenant_id", UUID.class));
                    value.setCommunityId(rs.getObject("community_id", UUID.class));
                    value.setTaskId(rs.getObject("collection_task_id", UUID.class));
                    value.setStage(rs.getInt("stage")); value.setStatus(rs.getString("status"));
                    value.setSkipReason(rs.getString("skip_reason")); value.setContent(rs.getString("content"));
                    value.setTemplateId(rs.getString("template_id")); value.setChannel(rs.getString("channel"));
                    value.setCreatedAt(rs.getTimestamp("created_at").toInstant());
                    value.setUpdatedAt(rs.getTimestamp("updated_at").toInstant());
                    return value;
                }, tenantId, communityId, taskId, id).stream().findFirst();
    }

    @Override
    public int skipPendingOrDraft(UUID tenantId, UUID communityId, UUID taskId, UUID id, String reason) {
        return jdbc.update("UPDATE collection_reminder SET status='SKIPPED', skip_reason=?, updated_at=NOW() "
                        + "WHERE tenant_id=? AND community_id=? AND collection_task_id=? AND id=? "
                        + "AND status IN ('PENDING','DRAFT_LETTER')",
                reason, tenantId, communityId, taskId, id);
    }

    @Override
    public int transitionStatus(UUID tenantId, UUID id, String fromStatus, String toStatus, String content) {
        return jdbc.update("UPDATE collection_reminder SET status=?, content=COALESCE(?, content), updated_at=NOW() "
                        + "WHERE tenant_id=? AND id=? AND status=?",
                toStatus, content, tenantId, id, fromStatus);
    }

    @Override
    public int refreshRetryableContent(UUID tenantId, UUID communityId, UUID taskId, UUID reminderId,
            String expectedStatus, String templateId, String content, String channel) {
        return jdbc.update("UPDATE collection_reminder SET template_id=COALESCE(?,template_id), "
                        + "content=COALESCE(?,content), channel=COALESCE(?,channel), updated_at=NOW() "
                        + "WHERE tenant_id=? AND community_id=? AND collection_task_id=? AND id=? "
                        + "AND status=? AND status IN ('PENDING','FAILED','RETRY')",
                templateId, content, channel, tenantId, communityId, taskId, reminderId, expectedStatus);
    }
}
