package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.CommunicationSummaryQueryService;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * 沟通摘要只读查询实现（14.f）。
 *
 * <p>催缴通知专用会话（source=COLLECTION_REMINDER，owner+unit 唯一）全量统计；
 * 普通会话按同一 owner+unit 维度统计窗口内消息，明确不绑定欠费任务。
 * 只读聚合，不返回消息正文。</p>
 */
@Repository
public class CommunicationSummaryQueryServiceImpl implements CommunicationSummaryQueryService {

    private final JdbcTemplate jdbc;

    public CommunicationSummaryQueryServiceImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public CommunicationSummary summary(UUID tenantId, UUID communityId, UUID ownerAccountId,
                                        UUID unitId, Instant sinceInclusive) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());

        Long notificationCount = jdbc.queryForObject("""
                SELECT count(*) FROM message m
                  JOIN conversation c ON c.id = m.conversation_id
                 WHERE c.tenant_id=? AND c.community_id=? AND c.owner_account_id=? AND c.unit_id=?
                   AND c.source=?
                """, Long.class, tenantId, communityId, ownerAccountId, unitId,
                Conversation.SOURCE_COLLECTION_REMINDER);
        Timestamp notificationLast = jdbc.queryForObject("""
                SELECT max(m.created_at) FROM message m
                  JOIN conversation c ON c.id = m.conversation_id
                 WHERE c.tenant_id=? AND c.community_id=? AND c.owner_account_id=? AND c.unit_id=?
                   AND c.source=?
                """, Timestamp.class, tenantId, communityId, ownerAccountId, unitId,
                Conversation.SOURCE_COLLECTION_REMINDER);
        String notificationDirection = notificationLast == null ? null : jdbc.queryForObject("""
                SELECT m.sender_type FROM message m
                  JOIN conversation c ON c.id = m.conversation_id
                 WHERE c.tenant_id=? AND c.community_id=? AND c.owner_account_id=? AND c.unit_id=?
                   AND c.source=? AND m.created_at=?
                 ORDER BY m.id DESC LIMIT 1
                """, String.class, tenantId, communityId, ownerAccountId, unitId,
                Conversation.SOURCE_COLLECTION_REMINDER, notificationLast);

        Long recentCount = jdbc.queryForObject("""
                SELECT count(*) FROM message m
                  JOIN conversation c ON c.id = m.conversation_id
                 WHERE c.tenant_id=? AND c.community_id=? AND c.owner_account_id=? AND c.unit_id=?
                   AND c.source<>? AND m.created_at >= ?
                """, Long.class, tenantId, communityId, ownerAccountId, unitId,
                Conversation.SOURCE_COLLECTION_REMINDER, Timestamp.from(sinceInclusive));
        Timestamp recentLast = jdbc.queryForObject("""
                SELECT max(m.created_at) FROM message m
                  JOIN conversation c ON c.id = m.conversation_id
                 WHERE c.tenant_id=? AND c.community_id=? AND c.owner_account_id=? AND c.unit_id=?
                   AND c.source<>? AND m.created_at >= ?
                """, Timestamp.class, tenantId, communityId, ownerAccountId, unitId,
                Conversation.SOURCE_COLLECTION_REMINDER, Timestamp.from(sinceInclusive));

        return new CommunicationSummary(
                notificationCount == null ? 0 : notificationCount,
                notificationLast == null ? null : notificationLast.toInstant(),
                notificationDirection,
                recentCount == null ? 0 : recentCount,
                recentLast == null ? null : recentLast.toInstant());
    }
}
