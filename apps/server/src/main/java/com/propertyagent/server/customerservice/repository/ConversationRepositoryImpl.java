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

    /** 客服 Agent 预置 scope_id（Domain Model ENTITY-AGT-002 约定；不跨模块引用 agentbridge 常量，ADR-021）。 */
    private static final UUID CUSTOMER_SERVICE_AGENT_SCOPE_ID =
            UUID.fromString("a0000000-0000-0000-0000-000000000001");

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
    public Optional<Conversation> findByIdInCommunity(UUID tenantId, UUID communityId, UUID conversationId) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                        .eq(Conversation::getTenantId, tenantId)
                        .eq(Conversation::getCommunityId, communityId)
                        .eq(Conversation::getId, conversationId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<Conversation> lockByIdInCommunity(UUID tenantId, UUID communityId, UUID conversationId) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                        .eq(Conversation::getTenantId, tenantId)
                        .eq(Conversation::getCommunityId, communityId)
                        .eq(Conversation::getId, conversationId)
                        .last("FOR UPDATE"))
                .stream().findFirst();
    }

    @Override
    public Optional<Conversation> lockByIdForNoKeyUpdate(UUID tenantId, UUID communityId, UUID conversationId) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                        .eq(Conversation::getTenantId, tenantId)
                        .eq(Conversation::getCommunityId, communityId)
                        .eq(Conversation::getId, conversationId)
                        .last("FOR NO KEY UPDATE"))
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
    public Optional<UUID> findLatestIdByCommunityOwnerAndUnit(UUID tenantId, UUID communityId,
            UUID ownerAccountId, UUID unitId) {
        return conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                        .select(Conversation::getId)
                        .eq(Conversation::getTenantId, tenantId)
                        .eq(Conversation::getCommunityId, communityId)
                        .eq(Conversation::getOwnerAccountId, ownerAccountId)
                        .eq(Conversation::getUnitId, unitId)
                        // 27.d-S1：扫描/Agent 等 EXISTING_ONLY 路径只复用普通客服会话，
                        // 不得把 AGENT 消息写入系统催缴专用会话或翻转其人工待处理状态。
                        .ne(Conversation::getSource, Conversation.SOURCE_COLLECTION_REMINDER)
                        .orderByDesc(Conversation::getUpdatedAt)
                        .orderByDesc(Conversation::getId)
                        .last("LIMIT 1"))
                .stream().map(Conversation::getId).findFirst();
    }

    @Override
    public long countForStaff(UUID tenantId, UUID communityId, String status, String controlState, String keyword) {
        return conversationMapper.selectCount(buildStaffWrapper(tenantId, communityId, status, controlState, keyword));
    }

    @Override
    public List<Conversation> pageForStaff(UUID tenantId, UUID communityId, String status, String controlState,
                                           String keyword, long offset, int limit) {
        return conversationMapper.selectList(buildStaffWrapper(tenantId, communityId, status, controlState, keyword)
                .orderByDesc(Conversation::getUpdatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    private LambdaQueryWrapper<Conversation> buildStaffWrapper(UUID tenantId, UUID communityId, String status,
                                                               String controlState, String keyword) {
        LambdaQueryWrapper<Conversation> wrapper = new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getTenantId, tenantId)
                .eq(Conversation::getCommunityId, communityId);
        if (status != null && !status.isBlank()) {
            wrapper.eq(Conversation::getStatus, status);
        }
        if ("PAUSED".equals(controlState)) {
            // D26/ADR-021：客服 Agent、Owner、Conversation 任一适用 scope 有效暂停即命中；
            // 集合谓词下推数据库，替代逐会话 isPaused（无 N+1、无无界 ID 物化）。
            wrapper.apply("EXISTS (SELECT 1 FROM agent_control ac "
                            + "WHERE ac.tenant_id = {0} AND ac.community_id = {1} AND ac.state = 'PAUSED' "
                            + "AND ((ac.scope_type = 'CONVERSATION' AND ac.scope_id = conversation.id) "
                            + "OR (ac.scope_type = 'OWNER' AND ac.scope_id = conversation.owner_account_id) "
                            + "OR (ac.scope_type = 'AGENT' AND ac.scope_id = {2})))",
                    tenantId, communityId, CUSTOMER_SERVICE_AGENT_SCOPE_ID);
        } else if (controlState != null && !controlState.isBlank()) {
            wrapper.eq(Conversation::getControlState, controlState);
        }
        applyKeyword(wrapper, tenantId, communityId, keyword);
        return wrapper;
    }

    /**
     * keyword 三段并集以数据库内 EXISTS 谓词表达（ADR-021/M2 约束 1，M5 Review ⚠️-2）：
     * 姓名段/房屋段/消息内容段不向 Java 下推 ID 列表，与统计侧共享同一匹配语义
     * （字面子串、LIKE 转义后参数化绑定）。
     */
    private void applyKeyword(LambdaQueryWrapper<Conversation> wrapper,
                              UUID tenantId, UUID communityId, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return;
        }
        String escaped = escapeLike(keyword.trim());
        wrapper.and(inner -> inner.apply(
                "(EXISTS (SELECT 1 FROM owner_account oa "
                        + "JOIN owner_contact oc ON oc.id = oa.contact_id "
                        + "WHERE oc.tenant_id = {0} AND oc.community_id = {1} "
                        + "AND oa.id = conversation.owner_account_id "
                        + "AND oc.name LIKE '%' || {2} || '%' ESCAPE '\\') "
                        + "OR EXISTS (SELECT 1 FROM property_unit pu "
                        + "WHERE pu.tenant_id = {0} AND pu.community_id = {1} "
                        + "AND pu.id = conversation.unit_id "
                        + "AND pu.name LIKE '%' || {2} || '%' ESCAPE '\\') "
                        + "OR EXISTS (SELECT 1 FROM message km "
                        + "WHERE km.tenant_id = {0} AND km.community_id = {1} "
                        + "AND km.conversation_id = conversation.id "
                        + "AND km.content LIKE '%' || {2} || '%' ESCAPE '\\'))",
                tenantId, communityId, escaped));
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
