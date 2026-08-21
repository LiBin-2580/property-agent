package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.domain.Message;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 消息仓库（customerservice 边界内的数据访问契约）。
 *
 * <p>只读 + 插入，无更新/删除（消息不可变，FR-CS-009）。</p>
 */
public interface MessageRepository {

    void insert(Message message);

    /** 对话内消息按时间升序（假设 5）。 */
    List<Message> listByConversation(UUID tenantId, UUID conversationId);

    /** 批量取每条对话最后一条消息（列表预览组装）。 */
    Map<UUID, Message> findLastByConversationIds(UUID tenantId, List<UUID> conversationIds);
}