package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.domain.ConversationControlEvent;

import java.util.Optional;
import java.util.UUID;

/**
 * 接管/归还控制事件仓库（STATE-CS-001 控制状态审计）。
 *
 * <p>只追加（System Design §8.3）：接管/归还历史不覆盖、不更新；
 * 最新事件用于判定当前接管人（conversation 表无接管人字段，
 * P004-M3-3 spec 假设 1）。</p>
 */
public interface ConversationControlEventRepository {

    /** 追加一条控制事件（与对话状态更新同事务，失败整体回滚）。 */
    void insert(ConversationControlEvent event);

    /** 最新一条控制事件（occurred_at 倒序第一条），无事件返回 empty。 */
    Optional<ConversationControlEvent> findLatestByConversationId(UUID tenantId, UUID conversationId);
}
