package com.propertyagent.server.knowledge.api;

import java.util.Set;
import java.util.UUID;

/**
 * 知识检索可信范围（P018 §5.1）。
 *
 * <p>由服务端根据已验证的 Agent Run / 登录会话身份推导，禁止任何检索或内部工具
 * 请求体携带 {@code tenantId/communityId/audience/status/role/agentType}。所有
 * Wiki 目录装配、章节读取、管理端人工读与引用复核都必须显式传入本对象。</p>
 *
 * @param tenantId          可信租户
 * @param communityId       可信小区
 * @param allowedAudiences  当前调用方可见的已发布受众集合
 * @param activeStaffRoles  当前调用方在小区的库内活角色（用于 STAFF.allowed_roles 匹配）
 * @param callerType        调用方类型（决定后续目录/章节裁剪规则）
 */
public record WikiScope(
        UUID tenantId,
        UUID communityId,
        Set<String> allowedAudiences,
        Set<String> activeStaffRoles,
        CallerType callerType) {

    /** 空角色集合的哨兵：SQL 侧经 {@code string_to_array} 后不与任何已知角色匹配。 */
    public static final String NO_ROLE = "-";

    /** 调用方类型（Phase 1 仅客服与内部员工；维修/追缴在 Phase 3 接入）。 */
    public enum CallerType {
        CUSTOMER_SERVICE,
        INTERNAL_STAFF,
        INTERNAL_AGENT
    }

    public WikiScope {
        if (tenantId == null || communityId == null) {
            throw new IllegalArgumentException("WikiScope 必须携带可信 Tenant/Community");
        }
        if (callerType == null) {
            throw new IllegalArgumentException("WikiScope 必须携带调用方类型");
        }
        allowedAudiences = allowedAudiences == null ? Set.of() : Set.copyOf(allowedAudiences);
        activeStaffRoles = activeStaffRoles == null ? Set.of() : Set.copyOf(activeStaffRoles);
    }

    /** 客服 Agent（AGENT-001）：仅业主受众。 */
    public static WikiScope customerService(UUID tenantId, UUID communityId) {
        return new WikiScope(tenantId, communityId, Set.of(KnowledgeAudience.OWNER),
                Set.of(), CallerType.CUSTOMER_SERVICE);
    }

    /** 内部员工助手（P017-T10 {@code kb.article.search}）：ROLE-001 可见全部内部受众。 */
    public static WikiScope internalStaff(UUID tenantId, UUID communityId, Set<String> activeRoles) {
        return new WikiScope(tenantId, communityId,
                Set.of(KnowledgeAudience.OWNER, KnowledgeAudience.STAFF,
                        KnowledgeAudience.REPAIR, KnowledgeAudience.COLLECTION),
                activeRoles, CallerType.INTERNAL_STAFF);
    }

    /** 受众枚举常量（与数据库 CHECK 一致）。 */
    public static final class KnowledgeAudience {
        public static final String OWNER = "OWNER";
        public static final String STAFF = "STAFF";
        public static final String REPAIR = "REPAIR";
        public static final String COLLECTION = "COLLECTION";

        private KnowledgeAudience() {
        }
    }
}
