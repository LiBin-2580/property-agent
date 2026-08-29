package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionNotificationPort;
import com.propertyagent.server.customerservice.application.MessageSendService;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 催缴通知适配器（通过 customerservice 公开端口写入业主 Web 消息）。
 *
 * <p>禁止 collection 直写 conversation/message 表。</p>
 */
@Component
public class CollectionNotificationAdapter implements CollectionNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(CollectionNotificationAdapter.class);

    private final ConversationRepository conversationRepository;
    private final MessageSendService messageSendService;

    public CollectionNotificationAdapter(ConversationRepository conversationRepository,
                                          MessageSendService messageSendService) {
        this.conversationRepository = conversationRepository;
        this.messageSendService = messageSendService;
    }

    @Override
    public UUID sendOwnerReminder(UUID tenantId, UUID communityId, UUID ownerAccountId,
                                   UUID unitId, String content, String businessKey) {
        Conversation conversation = conversationRepository
                .pageByOwner(tenantId, ownerAccountId, 0, 1)
                .stream().findFirst().orElse(null);

        if (conversation == null) {
            log.info("业主无活跃对话，跳过催缴通知 tenantId={} ownerAccountId={} businessKey={}",
                    tenantId, ownerAccountId, businessKey);
            return null;
        }

        TenantContext ctx = new TenantContext(tenantId, communityId, null);
        var result = messageSendService.sendAgentReply(
                ctx, conversation, content, "ANSWER", null, null, businessKey);
        log.info("催缴通知已发送 conversationId={} businessKey={}", conversation.getId(), businessKey);
        return result.response().id();
    }
}
