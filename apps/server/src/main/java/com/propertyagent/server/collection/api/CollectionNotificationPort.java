package com.propertyagent.server.collection.api;

import java.util.UUID;

/**
 * 催缴通知写入端口（@NamedInterface）。
 *
 * <p>通过 customerservice.api 公开端口写入业主 Web 消息。
 * 禁止 collection 直写 conversation/message 表。</p>
 */
public interface CollectionNotificationPort {

    /**
     * 向业主发送催缴提醒消息。
     *
     * @param tenantId       租户 ID
     * @param communityId    社区 ID
     * @param ownerAccountId 业主账号 ID
     * @param unitId         房屋 ID
     * @param content        消息内容
     * @param businessKey    幂等业务键
     * @return 消息 ID（用于关联）
     */
    UUID sendOwnerReminder(UUID tenantId, UUID communityId, UUID ownerAccountId,
                           UUID unitId, String content, String businessKey);

    /**
     * 写入系统催缴通知（27.d-S1）：只复用或创建 source=COLLECTION_REMINDER 的专用会话。
     *
     * <p>异常向上抛出，由调用方事务整体回滚；人工待处理时返回
     * {@link Delivery.Outcome#HUMAN_FOLLOWUP_PENDING} 且不写消息。</p>
     */
    Delivery sendCollectionNotification(UUID tenantId, UUID communityId, UUID ownerAccountId,
                                        UUID unitId, String content, String businessKey,
                                        com.propertyagent.server.customerservice.api.SystemNotificationOrigin origin);

    record Delivery(UUID conversationId, UUID messageId, Outcome outcome) {
        public enum Outcome { SENT, HUMAN_FOLLOWUP_PENDING }
    }
}
