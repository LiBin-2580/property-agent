package com.propertyagent.server.identity.repository;

import com.propertyagent.server.identity.domain.InternalAccount;
import com.propertyagent.server.identity.domain.RoleAssignment;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 内部账号仓库接口（identity 模块内部使用）。
 *
 * <p>所有查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * 唯一性依赖数据库约束 + 应用层预检（System Design §9.3）。</p>
 */
public interface InternalAccountRepository {

    Optional<InternalAccount> findById(UUID tenantId, UUID accountId);

    /** 按登录标识（username）查询，username 在 Tenant 内唯一（ENTITY-IDN-001）。 */
    Optional<InternalAccount> findByUsername(UUID tenantId, String username);

    Map<UUID, String> findDisplayNames(UUID tenantId, List<UUID> accountIds);
    boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID accountId);

    /** 查询全部启用且具有 ROLE-004 的账号（id + displayName），供 Agent 派单候选。 */
    java.util.List<RepairerCandidateInfo> listActiveRepairers(UUID tenantId, UUID communityId);

    record RepairerCandidateInfo(UUID id, String displayName) {}

    /** 分页查询，role/status 为可选筛选；sort 为服务端白名单字段（契约 SortParam）。 */
    List<InternalAccount> list(UUID tenantId, String role, String status, String sort, long offset, int limit);

    long count(UUID tenantId, String role, String status);

    void insert(InternalAccount account);

    /** 乐观锁更新（@Version），返回受影响行数；0 表示版本冲突或对象不存在。 */
    int update(InternalAccount account);

    /** 当前有效角色列表（effective_to IS NULL），按角色名排序。 */
    List<String> findEffectiveRoles(UUID tenantId, UUID accountId);

    /** 结束指定账号指定角色的有效分配（差量替换，实现注记 4）。 */
    void endEffectiveAssignments(UUID tenantId, UUID accountId, List<String> roles, Instant effectiveTo);

    /** 插入新角色分配（批量，实现注记 4）。 */
    void insertAssignments(UUID tenantId, UUID accountId, List<String> roles, Instant effectiveFrom);

    /** 查询指定账号的当前有效角色分配记录。 */
    List<RoleAssignment> findEffectiveAssignments(UUID tenantId, UUID accountId);
}
