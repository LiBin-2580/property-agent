package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.customerservice.api.AgentMessageService;
import com.propertyagent.server.customerservice.api.CollectionNotificationConversationService;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.customerservice.api.SystemNotificationOrigin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 催缴通知适配器（通过 customerservice 公开端口写入业主 Web 消息）。
 *
 * <p>禁止 collection 直写 conversation/message 表。
 * 使用 AgentMessageService、ConversationContextQueryService 与
 * CollectionNotificationConversationService（@NamedInterface），
 * 不依赖 customerservice 内部类型，符合 ADR-015。</p>
 */
@Component
public class CollectionNotificationAdapter implements CollectionNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(CollectionNotificationAdapter.class);

    private final AgentMessageService agentMessageService;
    private final ConversationContextQueryService conversationQueryService;
    private final CollectionNotificationConversationService notificationConversations;

    public CollectionNotificationAdapter(AgentMessageService agentMessageService,
                                          ConversationContextQueryService conversationQueryService,
                                          CollectionNotificationConversationService notificationConversations) {
        this.agentMessageService = agentMessageService;
        this.conversationQueryService = conversationQueryService;
        this.notificationConversations = notificationConversations;
    }

    @Override
    public Delivery sendCollectionNotification(UUID tenantId, UUID communityId, UUID ownerAccountId,
            UUID unitId, String content, String businessKey, SystemNotificationOrigin origin) {
        var result = notificationConversations.sendSystemNotification(
                new CollectionNotificationConversationService.NotificationCommand(
                        tenantId, communityId, ownerAccountId, unitId, content, businessKey, origin));
        log.info("系统催缴通知 conversationId={} messageId={} created={} reopened={} outcome={} businessKey={}",
                result.conversationId(), result.messageId(), result.conversationCreated(),
                result.conversationReopened(), result.outcome(), businessKey);
        return new Delivery(result.conversationId(), result.messageId(),
                result.outcome() == CollectionNotificationConversationService.Outcome.SENT
                        ? Delivery.Outcome.SENT : Delivery.Outcome.HUMAN_FOLLOWUP_PENDING);
    }

    @Override
    public UUID sendOwnerReminder(UUID tenantId, UUID communityId, UUID ownerAccountId,
                                   UUID unitId, String content, String businessKey) {
        // 通过公开 API 查找业主最近的对话 ID（不再直查 conversation 表）
        UUID conversationId = conversationQueryService
                .findLatestConversationId(tenantId, communityId, ownerAccountId, unitId)
                .orElse(null);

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
