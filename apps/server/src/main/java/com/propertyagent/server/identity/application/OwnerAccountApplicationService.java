package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.identity.api.OwnerAccountWriteService;
import com.propertyagent.server.identity.domain.OwnerAccount;
import com.propertyagent.server.identity.dto.OwnerAccountPage;
import com.propertyagent.server.identity.dto.OwnerAccountResponse;
import com.propertyagent.server.identity.repository.OwnerAccountRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 业主账号应用服务（P003-M2-2 假设 2/4：identity 模块归属，M2-2 只实现只读；
 * P003-M2-3 假设 2：扩展 owner_account 创建暴露面供 importjob confirmImport）。
 *
 * <p>只读查询供契约 OwnerAccountController 与 property 模块公开调用
 * （System Design §5.2 规则 1：property 不直查 owner_account 表）；
 * 写接口（create/update/disable/enable/reset/login）M2-4 在同一服务扩展。
 * 响应不含密码类字段（NFR-SEC-003）；units 恒为空列表（绑定信息接线 M2-4 收口）。</p>
 */
@Service
public class OwnerAccountApplicationService implements OwnerAccountQueryService, OwnerAccountWriteService {

    private static final Logger log = LoggerFactory.getLogger(OwnerAccountApplicationService.class);

    private final OwnerAccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;

    public OwnerAccountApplicationService(OwnerAccountRepository accountRepository,
                                          PasswordEncoder passwordEncoder) {
        this.accountRepository = accountRepository;
        this.passwordEncoder = passwordEncoder;
    }

    /** 查询单个业主账号（契约 GET /owner-accounts/{ownerAccountId}）。 */
    @Transactional(readOnly = true)
    public OwnerAccountResponse getOwnerAccount(UUID ownerAccountId) {
        TenantContext ctx = requireContext();
        OwnerAccount account = accountRepository.findById(ctx.tenantId(), ownerAccountId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在"));
        OwnerAccountBrief brief = accountRepository
                .findBriefs(ctx.tenantId(), List.of(ownerAccountId))
                .get(ownerAccountId);
        return toAccountResponse(account, brief);
    }

    /** 分页查询业主账号（契约 GET /owner-accounts，keyword 匹配手机号）。 */
    @Transactional(readOnly = true)
    public OwnerAccountPage listOwnerAccounts(String keyword, long offset, int limit) {
        TenantContext ctx = requireContext();
        List<OwnerAccount> accounts = accountRepository.list(ctx.tenantId(), keyword, offset, limit);
        long total = accountRepository.count(ctx.tenantId(), keyword);
        Map<UUID, OwnerAccountBrief> briefs = accounts.isEmpty() ? Map.of()
                : accountRepository.findBriefs(ctx.tenantId(),
                        accounts.stream().map(OwnerAccount::getId).toList());
        List<OwnerAccountResponse> items = accounts.stream()
                .map(a -> toAccountResponse(a, briefs.get(a.getId())))
                .toList();
        return new OwnerAccountPage(offset, limit, total, items);
    }

    /** 公开查询：批量账号摘要（property 模块组装绑定响应，System Design §5.2 规则 1）。 */
    @Override
    @Transactional(readOnly = true)
    public Map<UUID, OwnerAccountBrief> findBriefs(UUID tenantId, Collection<UUID> ownerAccountIds) {
        if (ownerAccountIds == null || ownerAccountIds.isEmpty()) {
            return Map.of();
        }
        return accountRepository.findBriefs(tenantId, new LinkedHashSet<>(ownerAccountIds));
    }

    // ---------- owner_account 写（P003-M2-3 假设 2：importjob confirmImport 创建账号） ----------

    @Override
    @Transactional(readOnly = true)
    public Optional<OwnerAccountBrief> findByPhone(UUID tenantId, String phone) {
        return accountRepository.findByPhone(tenantId, phone)
                .map(a -> new OwnerAccountBrief(a.getId(), a.getContactId(), null, a.getPhone(), a.getStatus()));
    }

    @Override
    @Transactional
    public OwnerAccountBrief createWithPlaceholderPassword(UUID tenantId, UUID communityId,
                                                           UUID contactId, String phone, UUID operatorId) {
        OwnerAccount account = new OwnerAccount();
        account.setId(UUID.randomUUID());
        account.setTenantId(tenantId);
        account.setCommunityId(communityId);
        account.setContactId(contactId);
        account.setPhone(phone);
        // 随机占位密码（Argon2id 哈希，不可直接登录；M2-4 resetOwnerPassword 后可用）
        account.setPasswordHash(passwordEncoder.encode(randomPlaceholderPassword()));
        account.setStatus(OwnerAccount.STATUS_ACTIVE);
        account.setCreatedBy(operatorId);
        account.setCreatedAt(Instant.now());
        account.setUpdatedBy(operatorId);
        account.setUpdatedAt(Instant.now());
        accountRepository.insert(account);
        log.info("导入创建业主账号 accountId={} phone={} tenantId={}",
                account.getId(), phone, tenantId);
        return new OwnerAccountBrief(account.getId(), contactId, null, phone, account.getStatus());
    }

    private static String randomPlaceholderPassword() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return "ph-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // ---------- 私有辅助 ----------

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    private OwnerAccountResponse toAccountResponse(OwnerAccount account, OwnerAccountBrief brief) {
        return new OwnerAccountResponse(
                account.getId(),
                account.getContactId(),
                brief != null ? brief.contactName() : null,
                account.getPhone(),
                account.getStatus(),
                List.of(),
                Objects.toString(account.getVersion(), null));
    }
}