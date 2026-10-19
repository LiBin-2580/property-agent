package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.domain.Conversation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 对话仓库（customerservice 边界内的数据访问契约）。
 */
public interface ConversationRepository {

    Optional<Conversation> findById(UUID tenantId, UUID conversationId);

    /** 响应快照重放前的当前可见性复核，显式双域并由 RLS 再次限定。 */
    Optional<Conversation> findByIdInCommunity(UUID tenantId, UUID communityId, UUID conversationId);

    /** 转单新 Key/过期 Key 分支锁定当前会话直到外层事务结束。 */
    Optional<Conversation> lockByIdInCommunity(UUID tenantId, UUID communityId, UUID conversationId);

    /**
     * 27.d-S1 回复串行化：以 FOR NO KEY UPDATE 锁定会话并读取最新版本。
     *
     * <p>系统通知路径同样使用 FOR NO KEY UPDATE，二者互斥但都与消息外键的
     * KEY SHARE 兼容；回复方先等通知事务提交，再基于最新 version 写入，
     * 避免“消息已插入但版本冲突回滚”导致业主消息丢失。</p>
     */
    Optional<Conversation> lockByIdForNoKeyUpdate(UUID tenantId, UUID communityId, UUID conversationId);

    /**
     * 按 conversationId 查询（selectList 纪律，P006-M4-2 ConversationContextQueryService 用）。
     *
     * @param tenantId       租户 ID
     * @param conversationId 对话 ID
     * @return Conversation 列表（0 或 1 条）
     */
    List<Conversation> findByConversationId(UUID tenantId, UUID conversationId);

    void insert(Conversation conversation);

    /** 乐观锁更新（version 匹配失败返回 0，调用方抛 VERSION_CONFLICT）。 */
    int update(Conversation conversation);

    /**
     * 条件更新 processing_state（不经乐观锁，假设 9）。
     *
     * @param tenantId        租户 ID
     * @param conversationId  对话 ID
     * @param processingState 新状态
     * @param updatedAt       更新时间
     * @return 更新行数（0 表示对话不存在）
     */
    int updateProcessingState(UUID tenantId, UUID conversationId, String processingState, Instant updatedAt);

    /** 将 OPEN/WAITING_STAFF 对话幂等标记为 WAITING_STAFF，其他状态不覆盖。 */
    int markWaitingStaff(UUID tenantId, UUID conversationId, Instant updatedAt);

    long countByOwner(UUID tenantId, UUID ownerAccountId);

    /** 业主未读对话计数（has_unread_for_owner = true）。 */
    long countUnreadByOwner(UUID tenantId, UUID ownerAccountId);

    /** 标记对话为已读（has_unread_for_owner = false，乐观锁：version 不匹配则跳过）。 */
    void markAsRead(UUID tenantId, UUID conversationId, Long expectedVersion);

    /** 业主视角对话分页（最近消息时间倒序 = updated_at 倒序，假设 5）。 */
    List<Conversation> pageByOwner(UUID tenantId, UUID ownerAccountId, long offset, int limit);

    Optional<UUID> findLatestIdByCommunityOwnerAndUnit(UUID tenantId, UUID communityId,
            UUID ownerAccountId, UUID unitId);

    /**
     * 客服视角对话计数（status/controlState 精确过滤 + keyword 三段并集
     * ——姓名段/房屋段/消息内容段，假设 1）。controlState=PAUSED 按 AgentControl
     * 任一适用 scope 的有效暂停事实过滤（D26、ADR-021 只读组合谓词）。
     */
    long countForStaff(UUID tenantId, UUID communityId, String status, String controlState, String keyword);

    List<Conversation> pageForStaff(UUID tenantId, UUID communityId, String status, String controlState,
                                    String keyword, long offset, int limit);

    /** 批量按 ID 查询（selectList 纪律，供 ConversationContextQueryService 批量组装 scopeName）。 */
    List<Conversation> findByIds(UUID tenantId, Collection<UUID> ids);
}
