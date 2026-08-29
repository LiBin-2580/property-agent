package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.customerservice.api.AgentMessageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 催缴通知适配器（通过 customerservice 公开端口写入业主 Web 消息）。
 *
 * <p>禁止 collection 直写 conversation/message 表。
 * 使用 AgentMessageService（@NamedInterface）和 JDBC 查询，不依赖 customerservice 内部类型。</p>
 */
@Component
public class CollectionNotificationAdapter implements CollectionNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(CollectionNotificationAdapter.class);

    private final AgentMessageService agentMessageService;
    private final JdbcTemplate jdbc;

    public CollectionNotificationAdapter(AgentMessageService agentMessageService, JdbcTemplate jdbc) {
        this.agentMessageService = agentMessageService;
        this.jdbc = jdbc;
    }

    @Override
    public UUID sendOwnerReminder(UUID tenantId, UUID communityId, UUID ownerAccountId,
                                   UUID unitId, String content, String businessKey) {
        // 查找业主最近的对话 ID（通过 JDBC 直查，避免依赖 ConversationRepository）
        UUID conversationId = jdbc.query(
                "SELECT id FROM conversation WHERE tenant_id = ? AND owner_account_id = ? ORDER BY updated_at DESC LIMIT 1",
                (rs, rowNum) -> UUID.fromString(rs.getString("id")),
                tenantId, ownerAccountId
        ).stream().findFirst().orElse(null);

        if (conversationId == null) {
            log.info("业主无活跃对话，跳过催缴通知 tenantId={} ownerAccountId={} businessKey={}",
                    tenantId, ownerAccountId, businessKey);
            return null;
        }

        // 通过 AgentMessageService 公开 API 发送消息
        UUID messageId = agentMessageService.sendAgentReply(
                tenantId, conversationId, content, "ANSWER", null, null, businessKey);
        log.info("催缴通知已发送 conversationId={} messageId={} businessKey={}",
                conversationId, messageId, businessKey);
        return messageId;
    }
}
