package com.propertyagent.server.knowledge.domain;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 知识页受众规则（P018 §4.1）。
 *
 * <p>{@code STAFF} 之外的受众不得配置 {@code allowedRoles}；{@code STAFF} 且
 * {@code allowedRoles} 为 {@code null}/空数组时仅 {@code ROLE-001}（经理）可见，
 * 绝不默认暴露给 {@code ROLE-002/003}。</p>
 */
public record KnowledgeAudienceRule(String audience, List<String> allowedRoles) {

    public static final String OWNER = "OWNER";
    public static final String STAFF = "STAFF";
    public static final String REPAIR = "REPAIR";
    public static final String COLLECTION = "COLLECTION";
    public static final String MANAGER_ROLE = "ROLE-001";

    public static final Set<String>KNOWN_AUDIENCES =
            Set.of(OWNER, STAFF, REPAIR, COLLECTION);
    private static final Set<String> KNOWN_STAFF_ROLES =
            Set.of("ROLE-001", "ROLE-002", "ROLE-003");

    public KnowledgeAudienceRule {
        if (!KNOWN_AUDIENCES.contains(audience)) {
            throw new IllegalArgumentException("未知知识受众: " + audience);
        }
        if (!STAFF.equals(audience) && allowedRoles != null) {
            throw new IllegalArgumentException("仅 STAFF 受众可配置 allowedRoles");
        }
        allowedRoles = allowedRoles == null ? null : List.copyOf(new LinkedHashSet<>(allowedRoles));
        if (allowedRoles != null) {
            for (String role : allowedRoles) {
                if (!KNOWN_STAFF_ROLES.contains(role)) {
                    throw new IllegalArgumentException("未知内部角色: " + role);
                }
            }
            if (allowedRoles.isEmpty()) {
                allowedRoles = null;
            }
        }
    }

    /**
     * 该受众规则是否对给定调用方可见。
     *
     * @param allowedAudiences 调用方允许的受众集合
     * @param callerRoles      调用方库内活角色
     */
    public boolean visibleTo(Collection<String> allowedAudiences, Collection<String> callerRoles) {
        if (allowedAudiences == null || !allowedAudiences.contains(audience)) {
            return false;
        }
        if (!STAFF.equals(audience)) {
            return true;
        }
        Set<String> roles = callerRoles == null ? Set.of() : Set.copyOf(callerRoles);
        if (allowedRoles == null || allowedRoles.isEmpty()) {
            return roles.contains(MANAGER_ROLE);
        }
        return allowedRoles.stream().anyMatch(roles::contains);
    }

    /**
     * 相对修改前是否构成“向业主开放或放宽内部角色”（I9 二次确认判定）。
     *
     * <p>新增 {@code OWNER}、新增带角色的 {@code STAFF}，或在已有 {@code STAFF}
     * 上追加角色需要确认；仅新增仅经理可见的 {@code STAFF}（无角色）不需要。</p>
     */
    public boolean broaderThan(KnowledgeAudienceRule before) {
        if (before == null) {
            if (OWNER.equals(audience)) {
                return true;
            }
            return STAFF.equals(audience) && allowedRoles != null && !allowedRoles.isEmpty();
        }
        if (OWNER.equals(audience) && !OWNER.equals(before.audience)) {
            return true;
        }
        if (!STAFF.equals(audience)) {
            return false;
        }
        Set<String> beforeRoles = before.allowedRoles == null
                ? Set.of() : Set.copyOf(before.allowedRoles);
        Set<String> afterRoles = allowedRoles == null ? Set.of() : Set.copyOf(allowedRoles);
        return !beforeRoles.containsAll(afterRoles);
    }
}
