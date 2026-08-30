package com.propertyagent.server.identity.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.identity.domain.InternalAccount;
import com.propertyagent.server.identity.domain.RoleAssignment;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 内部账号仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>Wrapper 不传出 Repository 边界（编码约定 §2.6）；分页查询手写
 * LIMIT/OFFSET（契约 OffsetParam/LimitParam 语义，稳定分页）。</p>
 */
@Repository
public class InternalAccountRepositoryImpl implements InternalAccountRepository {

    private final InternalAccountMapper accountMapper;
    private final RoleAssignmentMapper assignmentMapper;

    public InternalAccountRepositoryImpl(InternalAccountMapper accountMapper,
                                         RoleAssignmentMapper assignmentMapper) {
        this.accountMapper = accountMapper;
        this.assignmentMapper = assignmentMapper;
    }

    @Override
    public Optional<InternalAccount> findById(UUID tenantId, UUID accountId) {
        List<InternalAccount> accounts = accountMapper.selectList(new LambdaQueryWrapper<InternalAccount>()
                .eq(InternalAccount::getTenantId, tenantId)
                .eq(InternalAccount::getId, accountId)
                .last("LIMIT 1"));
        return accounts.stream().findFirst();
    }

    @Override
    public Optional<InternalAccount> findByUsername(UUID tenantId, String username) {
        List<InternalAccount> accounts = accountMapper.selectList(new LambdaQueryWrapper<InternalAccount>()
                .eq(InternalAccount::getTenantId, tenantId)
                .eq(InternalAccount::getUsername, username)
                .last("LIMIT 1"));
        return accounts.stream().findFirst();
    }

    @Override
    public Map<UUID, String> findDisplayNames(UUID tenantId, List<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        return accountMapper.selectList(new LambdaQueryWrapper<InternalAccount>()
                        .eq(InternalAccount::getTenantId, tenantId)
                        .in(InternalAccount::getId, accountIds))
                .stream().collect(Collectors.toMap(InternalAccount::getId,
                        account -> account.getDisplayName() == null ? account.getUsername() : account.getDisplayName(),
                        (left, right) -> left));
    }

    @Override
    public boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID accountId) {
        return !accountMapper.selectList(new LambdaQueryWrapper<InternalAccount>()
                .eq(InternalAccount::getTenantId, tenantId).eq(InternalAccount::getCommunityId, communityId)
                .eq(InternalAccount::getId, accountId).eq(InternalAccount::getStatus, InternalAccount.STATUS_ACTIVE)
                .apply("id IN (SELECT account_id FROM role_assignment WHERE tenant_id = {0} AND role = 'ROLE-004' AND effective_to IS NULL)", tenantId)
                .last("LIMIT 1")).isEmpty();
    }

    @Override
    public List<RepairerCandidateInfo> listActiveRepairers(UUID tenantId, UUID communityId) {
        return accountMapper.selectList(new LambdaQueryWrapper<InternalAccount>()
                .select(InternalAccount::getId, InternalAccount::getDisplayName, InternalAccount::getUsername)
                .eq(InternalAccount::getTenantId, tenantId)
                .eq(InternalAccount::getCommunityId, communityId)
                .eq(InternalAccount::getStatus, InternalAccount.STATUS_ACTIVE)
                .apply("id IN (SELECT account_id FROM role_assignment WHERE tenant_id = {0} AND role = 'ROLE-004' AND effective_to IS NULL)", tenantId))
                .stream()
                .map(a -> new RepairerCandidateInfo(a.getId(),
                        a.getDisplayName() != null ? a.getDisplayName() : a.getUsername()))
                .toList();
    }

    @Override
    public List<InternalAccount> list(UUID tenantId, String role, String status,
                                      String sort, long offset, int limit) {
        QueryWrapper<InternalAccount> wrapper = new QueryWrapper<InternalAccount>()
                .eq("tenant_id", tenantId);
        if (role != null && !role.isBlank()) {
            wrapper.apply("id IN (SELECT account_id FROM role_assignment"
                            + " WHERE tenant_id = {0} AND role = {1} AND effective_to IS NULL)",
                    tenantId, role);
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq("status", status);
        }
        String orderColumn = switch (sort == null ? "" : sort) {
            case "-createdAt" -> "-created_at";
            case "username" -> "username";
            case "-username" -> "-username";
            default -> "created_at";
        };
        boolean asc = !orderColumn.startsWith("-");
        String column = asc ? orderColumn : orderColumn.substring(1);
        // 排序列来自服务端白名单（switch 默认 createdAt），不会出现注入列名；
        // Lambda 式 orderBy 不支持字符串列名，白名单排序用 QueryWrapper 按列名排序。
        wrapper.orderBy(true, asc, column);
        wrapper.last("LIMIT " + limit + " OFFSET " + offset);
        return accountMapper.selectList(wrapper);
    }

    @Override
    public long count(UUID tenantId, String role, String status) {
        LambdaQueryWrapper<InternalAccount> wrapper = new LambdaQueryWrapper<InternalAccount>()
                .eq(InternalAccount::getTenantId, tenantId);
        if (role != null && !role.isBlank()) {
            wrapper.apply("id IN (SELECT account_id FROM role_assignment"
                            + " WHERE tenant_id = {0} AND role = {1} AND effective_to IS NULL)",
                    tenantId, role);
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq(InternalAccount::getStatus, status);
        }
        return accountMapper.selectCount(wrapper);
    }

    @Override
    public void insert(InternalAccount account) {
        accountMapper.insert(account);
    }

    @Override
    public int update(InternalAccount account) {
        return accountMapper.updateById(account);
    }

    @Override
    public List<String> findEffectiveRoles(UUID tenantId, UUID accountId) {
        return assignmentMapper.selectList(new LambdaQueryWrapper<RoleAssignment>()
                        .eq(RoleAssignment::getTenantId, tenantId)
                        .eq(RoleAssignment::getAccountId, accountId)
                        .isNull(RoleAssignment::getEffectiveTo))
                .stream()
                .map(RoleAssignment::getRole)
                .sorted()
                .toList();
    }

    @Override
    public void endEffectiveAssignments(UUID tenantId, UUID accountId, List<String> roles, Instant effectiveTo) {
        if (roles.isEmpty()) {
            return;
        }
        assignmentMapper.update(null, new LambdaUpdateWrapper<RoleAssignment>()
                .eq(RoleAssignment::getTenantId, tenantId)
                .eq(RoleAssignment::getAccountId, accountId)
                .in(RoleAssignment::getRole, roles)
                .isNull(RoleAssignment::getEffectiveTo)
                .set(RoleAssignment::getEffectiveTo, effectiveTo));
    }

    @Override
    public void insertAssignments(UUID tenantId, UUID accountId, List<String> roles, Instant effectiveFrom) {
        for (String role : roles) {
            RoleAssignment assignment = new RoleAssignment();
            assignment.setId(UUID.randomUUID());
            assignment.setTenantId(tenantId);
            assignment.setAccountId(accountId);
            assignment.setRole(role);
            assignment.setEffectiveFrom(effectiveFrom);
            assignmentMapper.insert(assignment);
        }
    }

    @Override
    public List<RoleAssignment> findEffectiveAssignments(UUID tenantId, UUID accountId) {
        return assignmentMapper.selectList(new LambdaQueryWrapper<RoleAssignment>()
                .eq(RoleAssignment::getTenantId, tenantId)
                .eq(RoleAssignment::getAccountId, accountId)
                .isNull(RoleAssignment::getEffectiveTo));
    }
}
