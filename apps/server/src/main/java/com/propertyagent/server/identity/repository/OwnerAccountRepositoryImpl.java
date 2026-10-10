package com.propertyagent.server.identity.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.domain.OwnerAccount;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 业主账号仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>Wrapper 不传出 Repository 边界（编码约定 §2.6）；查询一律 selectList
 * （P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor）。</p>
 */
@Repository
public class OwnerAccountRepositoryImpl implements OwnerAccountRepository {

    private final OwnerAccountMapper accountMapper;

    public OwnerAccountRepositoryImpl(OwnerAccountMapper accountMapper) {
        this.accountMapper = accountMapper;
    }

    @Override
    public Optional<OwnerAccount> findById(UUID tenantId, UUID accountId) {
        return accountMapper.selectList(new LambdaQueryWrapper<OwnerAccount>()
                        .eq(OwnerAccount::getTenantId, tenantId)
                        .eq(OwnerAccount::getId, accountId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public boolean lockActiveForStaffConversation(UUID tenantId, UUID communityId, UUID accountId) {
        return accountMapper.lockActiveForStaffConversation(tenantId, communityId, accountId) != null;
    }

    @Override
    public List<OwnerAccount> list(UUID tenantId, String keyword, long offset, int limit) {
        QueryWrapper<OwnerAccount> wrapper = new QueryWrapper<OwnerAccount>()
                .eq("tenant_id", tenantId);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like("phone", keyword);
        }
        wrapper.orderByAsc("phone");
        wrapper.last("LIMIT " + limit + " OFFSET " + offset);
        return accountMapper.selectList(wrapper);
    }

    @Override
    public long count(UUID tenantId, String keyword) {
        LambdaQueryWrapper<OwnerAccount> wrapper = new LambdaQueryWrapper<OwnerAccount>()
                .eq(OwnerAccount::getTenantId, tenantId);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(OwnerAccount::getPhone, keyword);
        }
        return accountMapper.selectCount(wrapper);
    }

    @Override
    public long countCreated(UUID tenantId, UUID communityId, Instant fromInclusive, Instant toExclusive) {
        return accountMapper.countCreated(tenantId, communityId, fromInclusive, toExclusive);
    }

    @Override
    public Map<UUID, OwnerAccount> findByIds(UUID tenantId, Collection<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        return accountMapper.selectList(new LambdaQueryWrapper<OwnerAccount>()
                        .eq(OwnerAccount::getTenantId, tenantId)
                        .in(OwnerAccount::getId, accountIds))
                .stream()
                .collect(Collectors.toMap(OwnerAccount::getId, Function.identity()));
    }

    @Override
    public Optional<OwnerAccount> findByPhone(UUID tenantId, String phone) {
        return accountMapper.selectList(new LambdaQueryWrapper<OwnerAccount>()
                        .eq(OwnerAccount::getTenantId, tenantId)
                        .eq(OwnerAccount::getPhone, phone)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<OwnerAccount> findByContactId(UUID tenantId, UUID contactId) {
        return accountMapper.selectList(new LambdaQueryWrapper<OwnerAccount>()
                        .eq(OwnerAccount::getTenantId, tenantId)
                        .eq(OwnerAccount::getContactId, contactId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public void insert(OwnerAccount account) {
        accountMapper.insert(account);
    }

    @Override
    public int update(OwnerAccount account) {
        return accountMapper.updateById(account);
    }

    @Override
    public Optional<String> findContactName(UUID tenantId, UUID contactId) {
        return Optional.ofNullable(accountMapper.selectContactName(tenantId, contactId));
    }

    @Override
    public List<UUID> findIdsByKeyword(UUID tenantId, String keyword) {
        return accountMapper.selectAccountIdsByKeyword(tenantId, keyword == null ? "" : keyword.trim());
    }

    @Override
    public Map<UUID, OwnerAccountBrief> findBriefs(UUID tenantId, Collection<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        return accountMapper.selectBriefs(tenantId, accountIds).stream()
                .collect(Collectors.toMap(
                        row -> (UUID) row.get("account_id"),
                        row -> new OwnerAccountBrief(
                                (UUID) row.get("account_id"),
                                (UUID) row.get("contact_id"),
                                (String) row.get("contact_name"),
                                (String) row.get("phone"),
                                (String) row.get("status")),
                        (a, b) -> a,
                        LinkedHashMap::new));
    }
}
