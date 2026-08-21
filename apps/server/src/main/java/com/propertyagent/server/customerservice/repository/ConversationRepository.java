package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.domain.Conversation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 对话仓库（customerservice 边界内的数据访问契约）。
 */
public interface ConversationRepository {

    Optional<Conversation> findById(UUID tenantId, UUID conversationId);

    void insert(Conversation conversation);

    /** 乐观锁更新（version 匹配失败返回 0，调用方抛 VERSION_CONFLICT）。 */
    int update(Conversation conversation);

    long countByOwner(UUID tenantId, UUID ownerAccountId);

    /** 业主视角对话分页（最近消息时间倒序 = updated_at 倒序，假设 5）。 */
    List<Conversation> pageByOwner(UUID tenantId, UUID ownerAccountId, long offset, int limit);

    /**
     * 客服视角对话计数（status/controlState 精确过滤 + keyword 三段并集
     * ——姓名段/房屋段/消息内容段，假设 1）。
     */
    long countForStaff(UUID tenantId, String status, String controlState,
                       List<UUID> ownerAccountIds, List<UUID> unitIds, String keyword);

    List<Conversation> pageForStaff(UUID tenantId, String status, String controlState,
                                    List<UUID> ownerAccountIds, List<UUID> unitIds,
                                    String keyword, long offset, int limit);
}