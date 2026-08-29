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
}
