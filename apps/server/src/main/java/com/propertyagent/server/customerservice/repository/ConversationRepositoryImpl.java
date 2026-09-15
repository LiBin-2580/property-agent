package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.customerservice.domain.Conversation;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 对话仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律 selectList（P003 §12 发现 1：selectOne 不触发
 * TenantSqlInterceptor）；分页手写 LIMIT/OFFSET（M3-1 同款）；
 * keyword 三段并集：姓名段（ownerAccountIds）/房屋段（unitIds）/
 * 消息内容段（EXISTS 子查询），消息段 LIKE 先转义再经 apply 参数化
 * （% _ \ 转义，P004-M3-2 spec 假设 1）。</p>
 */
@Repository
public class ConversationRepositoryImpl implements ConversationRepository {

    private final ConversationMapper conversationMapper;

    public ConversationRepositoryImpl(ConversationMapper conversationMapper) {
        this.conversationMapper = conversationMapper;
    }

    @Override
    public Optional<Conversation> findById(UUID tenantId, UUID conversationId) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                        .eq(Conversation::getTenantId, tenantId)
                        .eq(Conversation::getId, conversationId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<Conversation> findByConversationId(UUID tenantId, UUID conversationId) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getId, conversationId));
    }

    @Override
    public void insert(Conversation conversation) {
        conversationMapper.insert(conversation);
    }

    @Override
    public int update(Conversation conversation) {
        return conversationMapper.updateById(conversation);
    }

    @Override
    public int updateProcessingState(UUID tenantId, UUID conversationId, String processingState, Instant updatedAt) {
        return conversationMapper.update(null, new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getId, conversationId)
                .set(Conversation::getProcessingState, processingState)
                .set(Conversation::getUpdatedAt, updatedAt));
    }

    @Override
    public int markWaitingStaff(UUID tenantId, UUID conversationId, Instant updatedAt) {
        return conversationMapper.update(null, new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getId, conversationId)
                .eq(Conversation::getControlState, Conversation.CONTROL_AGENT_ACTIVE)
                .in(Conversation::getStatus,
                        Conversation.STATUS_OPEN, Conversation.STATUS_WAITING_STAFF)
                .set(Conversation::getStatus, Conversation.STATUS_WAITING_STAFF)
                .setSql("version = version + 1")
                .set(Conversation::getUpdatedAt, updatedAt));
    }

    @Override
    public long countByOwner(UUID tenantId, UUID ownerAccountId) {
        return conversationMapper.selectCount(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getOwnerAccountId, ownerAccountId));
    }

    @Override
    public long countUnreadByOwner(UUID tenantId, UUID ownerAccountId) {
        return conversationMapper.selectCount(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getOwnerAccountId, ownerAccountId)
                .eq(Conversation::isHasUnreadForOwner, true));
    }

    @Override
    public void markAsRead(UUID tenantId, UUID conversationId, Long expectedVersion) {
        if (expectedVersion == null) return;
        conversationMapper.update(null, new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getId, conversationId)
                .eq(Conversation::getVersion, expectedVersion)
                .set(Conversation::isHasUnreadForOwner, false));
    }

    @Override
    public List<Conversation> pageByOwner(UUID tenantId, UUID ownerAccountId, long offset, int limit) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getOwnerAccountId, ownerAccountId)
                .orderByDesc(Conversation::getUpdatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countForStaff(UUID tenantId, String status, String controlState,
                              List<UUID> ownerAccountIds, List<UUID> unitIds, String keyword) {
        return conversationMapper.selectCount(buildStaffWrapper(tenantId, status, controlState,
                ownerAccountIds, unitIds, keyword));
    }

    @Override
    public List<Conversation> pageForStaff(UUID tenantId, String status, String controlState,
                                           List<UUID> ownerAccountIds, List<UUID> unitIds,
                                           String keyword, long offset, int limit) {
        return conversationMapper.selectList(buildStaffWrapper(tenantId, status, controlState,
                        ownerAccountIds, unitIds, keyword)
                .orderByDesc(Conversation::getUpdatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    private LambdaQueryWrapper<Conversation> buildStaffWrapper(UUID tenantId, String status,
                                                               String controlState,
                                                               List<UUID> ownerAccountIds,
                                                               List<UUID> unitIds,
                                                               String keyword) {
        LambdaQueryWrapper<Conversation> wrapper = new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId);
        if (status != null && !status.isBlank()) {
            wrapper.eq(Conversation::getStatus, status);
        }
        if (controlState != null && !controlState.isBlank()) {
            wrapper.eq(Conversation::getControlState, controlState);
        }
        applyKeyword(wrapper, ownerAccountIds, unitIds, keyword);
        return wrapper;
    }

    private void applyKeyword(LambdaQueryWrapper<Conversation> wrapper,
                              List<UUID> ownerAccountIds, List<UUID> unitIds, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return;
        }
        String escaped = escapeLike(keyword);
        wrapper.and(inner -> {
            boolean first = true;
            if (ownerAccountIds != null && !ownerAccountIds.isEmpty()) {
                inner.in(Conversation::getOwnerAccountId, ownerAccountIds);
                first = false;
            }
            if (unitIds != null && !unitIds.isEmpty()) {
                if (!first) {
                    inner.or();
                }
                inner.in(Conversation::getUnitId, unitIds);
                first = false;
            }
            if (!first) {
                inner.or();
            }
            inner.apply("EXISTS (SELECT 1 FROM message m "
                    + "WHERE m.conversation_id = conversation.id "
                    + "AND m.content LIKE '%' || {0} || '%' ESCAPE '\\')", escaped);
        });
    }

    /** LIKE 模式转义：\\ % _ 前缀反斜杠，配合 ESCAPE '\\' 使用。 */
    @Override
    public List<Conversation> findByIds(UUID tenantId, Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .in(Conversation::getId, ids));
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
