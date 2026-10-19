package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 系统催缴通知会话端口（@NamedInterface，27.d-S1）。
 *
 * <p>collection 模块通过本端口写入业主站内系统通知；禁止直写 conversation/message。
 * 会话按 tenant/community/owner/unit 唯一（source=COLLECTION_REMINDER），
 * 已结案会话在合法催缴时可重激活并留审计。</p>
 */
public interface CollectionNotificationConversationService {

    /**
     * 写入系统催缴通知。
     *
     * <p>调用方必须处于事务中；消息写入失败会向上抛出，由调用方整体回滚。
     * 人工待处理（会话 OPEN/WAITING_STAFF）时不写消息，返回
     * {@link Outcome#HUMAN_FOLLOWUP_PENDING}。</p>
     */
    NotificationResult sendSystemNotification(NotificationCommand command);

    record NotificationCommand(
            UUID tenantId,
            UUID communityId,
            UUID ownerAccountId,
            UUID unitId,
            String content,
            String businessKey,
            SystemNotificationOrigin origin) {
    }

    record NotificationResult(
            UUID conversationId,
            UUID messageId,
            boolean conversationCreated,
            boolean conversationReopened,
            Outcome outcome) {
    }

    enum Outcome { SENT, HUMAN_FOLLOWUP_PENDING }
}
