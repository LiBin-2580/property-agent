package com.propertyagent.server.workorder.repository;

import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;
import com.propertyagent.server.workorder.domain.ConversationWorkOrderSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 仅在 workorder 模块内读写来源表；SQL 全部显式携带 Tenant/Community。 */
@Repository
public class ConversationWorkOrderSourceRepositoryImpl implements ConversationWorkOrderSourceRepository {

    private final JdbcTemplate jdbc;

    public ConversationWorkOrderSourceRepositoryImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void activateContext(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
    }

    @Override
    public void insert(ConversationWorkOrderSource source) {
        jdbc.update("INSERT INTO conversation_work_order_source "
                        + "(id,tenant_id,community_id,conversation_id,source_message_id,source_sender_type,"
                        + "work_order_id,fingerprint_version,initial_request_hash,created_by) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?)",
                source.id(), source.tenantId(), source.communityId(), source.conversationId(),
                source.sourceMessageId(), source.senderType(), source.workOrderId(),
                source.fingerprintVersion(), source.initialRequestHash(), source.createdBy());
    }

    @Override
    public Optional<ConversationWorkOrderSource> findBySourceMessage(
            UUID tenantId, UUID communityId, UUID conversationId, UUID sourceMessageId) {
        return jdbc.query("SELECT * FROM conversation_work_order_source WHERE tenant_id=? AND community_id=? "
                        + "AND conversation_id=? AND source_message_id=?",
                this::map, tenantId, communityId, conversationId, sourceMessageId).stream().findFirst();
    }

    @Override
    public Optional<ConversationWorkOrderSource> findByWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId) {
        return jdbc.query("SELECT * FROM conversation_work_order_source WHERE tenant_id=? AND community_id=? "
                        + "AND work_order_id=?",
                this::map, tenantId, communityId, workOrderId).stream().findFirst();
    }

    @Override
    public List<ManualWorkOrderCommands.SourceSummary> listByConversation(
            UUID tenantId, UUID communityId, UUID conversationId) {
        return jdbc.query("SELECT s.work_order_id,s.source_message_id,s.created_at,w.no "
                        + "FROM conversation_work_order_source s JOIN work_order w "
                        + "ON w.tenant_id=s.tenant_id AND w.community_id=s.community_id AND w.id=s.work_order_id "
                        + "WHERE s.tenant_id=? AND s.community_id=? AND s.conversation_id=? "
                        + "ORDER BY s.created_at,s.work_order_id",
                (rs, row) -> new ManualWorkOrderCommands.SourceSummary(
                        rs.getObject("work_order_id", UUID.class), rs.getString("no"),
                        rs.getObject("source_message_id", UUID.class), rs.getTimestamp("created_at").toInstant()),
                tenantId, communityId, conversationId);
    }

    private ConversationWorkOrderSource map(ResultSet rs, int row) throws SQLException {
        return new ConversationWorkOrderSource(rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class), rs.getObject("community_id", UUID.class),
                rs.getObject("conversation_id", UUID.class), rs.getObject("source_message_id", UUID.class),
                rs.getString("source_sender_type"), rs.getObject("work_order_id", UUID.class),
                rs.getInt("fingerprint_version"), rs.getString("initial_request_hash"),
                rs.getObject("created_by", UUID.class),
                rs.getTimestamp("created_at").toInstant());
    }
}
