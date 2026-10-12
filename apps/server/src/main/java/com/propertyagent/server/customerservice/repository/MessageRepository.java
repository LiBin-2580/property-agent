package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.domain.Message;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 消息仓库（customerservice 边界内的数据访问契约）。
 *
 * <p>只读 + 插入，无更新/删除（消息不可变，FR-CS-009）。</p>
 */
public interface MessageRepository {

    void insert(Message message);

    /** 转单请求的单条来源查验，不加载无界会话消息列表。 */
    Optional<Message> findByIdInConversation(UUID tenantId, UUID communityId,
                                             UUID conversationId, UUID messageId);

    /** 对话内消息按时间升序（假设 5）。 */
    List<Message> listByConversation(UUID tenantId, UUID conversationId);

    /** Agent 本次 Run 使用的有界近期消息；排除当前触发消息，返回时间升序。 */
    List<Message> listRecentByConversation(UUID tenantId, UUID conversationId,
                                           UUID excludedMessageId, int limit);

    /** 批量取每条对话最后一条消息（列表预览组装）。 */
    Map<UUID, Message> findLastByConversationIds(UUID tenantId, List<UUID> conversationIds);
}
