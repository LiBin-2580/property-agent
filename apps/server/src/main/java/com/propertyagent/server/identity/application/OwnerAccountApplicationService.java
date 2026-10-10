package com.propertyagent.server.identity.application;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.identity.api.OwnerAccountWriteService;
import com.propertyagent.server.identity.api.StaffConversationOwnerEligibilityPort;
import com.propertyagent.server.identity.api.OwnerUnitQueryService;
import com.propertyagent.server.identity.domain.OwnerAccount;
import com.propertyagent.server.identity.dto.OwnerAccountCreateRequest;
import com.propertyagent.server.identity.dto.OwnerAccountPage;
import com.propertyagent.server.identity.dto.OwnerAccountResponse;
import com.propertyagent.server.identity.dto.OwnerAccountStatisticsResponse;
import com.propertyagent.server.identity.dto.OwnerAccountUpdateRequest;
import com.propertyagent.server.identity.dto.OwnerLoginRequest;
import com.propertyagent.server.identity.dto.OwnerMeResponse;
import com.propertyagent.server.identity.dto.ResetPasswordRequest;
import com.propertyagent.server.identity.repository.OwnerAccountRepository;
import com.propertyagent.server.identity.session.InternalSessionManager;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OwnerNotificationAccount;
import com.propertyagent.server.operations.api.OwnerNotificationAccountPort;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业主账号应用服务（P003-M2-2 假设 2/4：identity 模块归属，M2-2 只读；
 * P003-M2-3 假设 2：importjob confirmImport 创建暴露面；P003-M2-4 假设 3/4/5/7/11：
 * 业主登录/登出/Me 与账号全生命周期写端点）。
 *
 * <p>登录在事务内先以种子上下文执行 {@code set_config}（与 internalLogin 同哲学），
 * 之后所有查询走 FORCE RLS + 显式租户条件双保险；认证身份为
 * {@link OwnerAccountPrincipal}（name = 手机号，BR-005 会话撤销索引），角色恒 ROLE-005；
 * 写端点操作员为内部账号（ROLE-001/002，BR-007 门禁在 SecurityConfig）。</p>
 */
@Service
public class OwnerAccountApplicationService implements OwnerAccountQueryService, OwnerAccountWriteService,
        OwnerNotificationAccountPort, StaffConversationOwnerEligibilityPort {

    private static final ZoneId STATISTICS_ZONE = ZoneId.of("Asia/Shanghai");

    private static final Logger log = LoggerFactory.getLogger(OwnerAccountApplicationService.class);

    private static final int FAILURE_WINDOW_SECONDS = 600;
    private static final int FAILURE_THRESHOLD = 5;

    private final OwnerAccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;
    private final InternalSessionManager sessionManager;
    private final JdbcTemplate jdbcTemplate;
    private final OwnerUnitQueryService ownerUnitQueryService;
    private final AuditEventService auditEventService;
    private final Clock clock;

    private final UUID seedTenantId;
    private final UUID seedCommunityId;

    /** 业主登录失败滑动计数（仿 internalLogin 实现注记 2）：phone -> 最近失败时间。 */
    private final Map<String, Deque<Instant>> failureWindow = new ConcurrentHashMap<>();

    public OwnerAccountApplicationService(OwnerAccountRepository accountRepository,
                                          PasswordEncoder passwordEncoder,
                                          InternalSessionManager sessionManager,
                                          JdbcTemplate jdbcTemplate,
                                          OwnerUnitQueryService ownerUnitQueryService,
                                          AuditEventService auditEventService,
                                          Clock clock,
                                          @Value("${app.seed.tenant-id}") UUID seedTenantId,
                                          @Value("${app.seed.community-id}") UUID seedCommunityId) {
        this.accountRepository = accountRepository;
        this.passwordEncoder = passwordEncoder;
        this.sessionManager = sessionManager;
        this.jdbcTemplate = jdbcTemplate;
        this.ownerUnitQueryService = ownerUnitQueryService;
        this.auditEventService = auditEventService;
        this.clock = clock;
        this.seedTenantId = seedTenantId;
        this.seedCommunityId = seedCommunityId;
    }

    // ---------- 业主认证（P003-M2-4，契约 tag：owner-auth） ----------

    /** 业主登录（契约 POST /auth/owner/login），返回 OwnerMeResponse（与 me() 同组装）。 */
    @Transactional
    public OwnerMeResponse login(OwnerLoginRequest request, HttpServletRequest servletRequest) {
        injectSeedContext();
        if (isRateLimited(request.phone())) {
            // 10 分钟窗口内连续失败 ≥5 次进入限流（契约 429 RATE_LIMITED）；
            // 限流期间不再记录失败（窗口自然滑动过期后恢复）
            throw new BusinessException("RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS,
                    "登录尝试过于频繁，请稍后重试");
        }
        OwnerAccount account = accountRepository.findByPhone(seedTenantId, request.phone())
                .orElse(null);
        boolean valid = account != null
                && OwnerAccount.STATUS_ACTIVE.equals(account.getStatus())
                && passwordEncoder.matches(request.password(), account.getPasswordHash());
        if (!valid) {
            recordFailure(request.phone());
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "手机号或密码错误");
        }
        clearFailure(request.phone());

        OwnerAccountPrincipal principal =
                new OwnerAccountPrincipal(account.getId(), account.getPhone(), seedTenantId, seedCommunityId);
        List<GrantedAuthority> authorities = List.of((GrantedAuthority) new SimpleGrantedAuthority("ROLE-005"));
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(principal, null, authorities);
        // 可信租户上下文写入 details（TenantContext 约定，System Design §6.2）：
        // 后续请求经 TenantSqlInterceptor 读取并注入 RLS 事务局部变量；operatorId 供审计字段
        authentication.setDetails(new TenantContext(seedTenantId, seedCommunityId, account.getId()));

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        servletRequest.getSession(true).setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        log.info("业主登录成功 ownerAccountId={} phone={} tenantId={}",
                account.getId(), account.getPhone(), seedTenantId);
        return toMeResponse(principal);
    }

    /** 业主登出（契约 POST /auth/owner/logout）。 */
    public void logout(HttpServletRequest servletRequest) {
        SecurityContextHolder.clearContext();
        if (servletRequest.getSession(false) != null) {
            servletRequest.getSession(false).invalidate();
        }
        log.info("业主登出");
    }

    /** 当前业主信息（契约 GET /auth/owner/me，PAGE-OWN-001 房屋摘要）。 */
    @Transactional(readOnly = true)
    public OwnerMeResponse me() {
        OwnerAccountPrincipal principal = currentPrincipal();
        return toMeResponse(principal);
    }

    // ---------- 业主账号写（契约 tag：community，FR-ADM-006） ----------

    /** 查询可信 Tenant/Community 的上海自然周业主账号创建数（C07）。 */
    @Transactional(readOnly = true)
    public OwnerAccountStatisticsResponse getStatistics() {
        TenantContext context = TenantContext.current();
        if (context == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                    "缺少可信 Tenant 上下文");
        }
        Instant asOf = clock.instant();
        ZonedDateTime localNow = asOf.atZone(STATISTICS_ZONE);
        Instant weekStart = localNow.toLocalDate()
                .with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .atStartOfDay(STATISTICS_ZONE).toInstant();
        long count = accountRepository.countCreated(
                context.tenantId(), context.communityId(), weekStart, asOf);
        return new OwnerAccountStatisticsResponse(asOf, weekStart, count);
    }

    /** 创建业主账号（契约 POST /owner-accounts），初始密码由管理员设置（FR-ADM-006）。 */
    @Transactional
    public OwnerAccountResponse createOwnerAccount(OwnerAccountCreateRequest request) {
        InternalAccountPrincipal operator = currentInternalPrincipal();
        if (accountRepository.findByPhone(operator.tenantId(), request.phone()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "手机号已存在业主账号");
        }
        // 决策 8：一个联系人最多一个业主账号（含停用，停用代替删除语义下不重建）
        if (accountRepository.findByContactId(operator.tenantId(), request.contactId()).isPresent()) {
            throw new BusinessException("CONTACT_ACCOUNT_EXISTS", HttpStatus.CONFLICT, "该联系人已有业主账号");
        }
        // contactId 必须存在且同 Tenant（假设 7）：identity 只读引用 owner_contact（findBriefs 同模式）
        String contactName = accountRepository
                .findContactName(operator.tenantId(), request.contactId())
                .orElseThrow(() -> {
                    denied(operator.accountId(), "owner_contact", request.contactId(), "createOwnerAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "联系人不存在");
                });

        OwnerAccount account = new OwnerAccount();
        account.setId(UUID.randomUUID());
        account.setTenantId(operator.tenantId());
        account.setCommunityId(operator.communityId());
        account.setContactId(request.contactId());
        account.setPhone(request.phone());
        account.setPasswordHash(passwordEncoder.encode(request.password()));
        account.setStatus(OwnerAccount.STATUS_ACTIVE);
        account.setVersion(0L);
        account.setCreatedBy(operator.accountId());
        account.setCreatedAt(Instant.now());
        account.setUpdatedBy(operator.accountId());
        account.setUpdatedAt(Instant.now());
        accountRepository.insert(account);

        log.info("创建业主账号 operatorId={} ownerAccountId={} phone={} contactId={}",
                operator.accountId(), account.getId(), account.getPhone(), account.getContactId());
        return toAccountResponse(account,
                new OwnerAccountBrief(account.getId(), account.getContactId(), contactName,
                        account.getPhone(), account.getStatus()));
    }

    /** 更新业主账号（契约 PUT /owner-accounts/{ownerAccountId}），仅更新手机号。 */
    @Transactional
    public OwnerAccountResponse updateOwnerAccount(UUID ownerAccountId, OwnerAccountUpdateRequest request) {
        InternalAccountPrincipal operator = currentInternalPrincipal();
        OwnerAccount account = accountRepository
                .findById(operator.tenantId(), ownerAccountId)
                .orElseThrow(() -> {
                    denied(operator.accountId(), "owner_account", ownerAccountId, "updateOwnerAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在");
                });
        String oldPhone = account.getPhone();
        if (!oldPhone.equals(request.phone())
                && accountRepository.findByPhone(operator.tenantId(), request.phone()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "手机号已存在业主账号");
        }
        if (oldPhone.equals(request.phone())) {
            OwnerAccountBrief brief = accountRepository
                    .findBriefs(operator.tenantId(), List.of(ownerAccountId)).get(ownerAccountId);
            return toAccountResponse(account, brief);
        }

        account.setPhone(request.phone());
        account.setUpdatedBy(operator.accountId());
        account.setUpdatedAt(Instant.now());
        int updated = accountRepository.update(account);
        if (updated == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        // principal 索引以手机号为键；SQL 删除加入当前事务，审计失败时一并回滚。
        sessionManager.revokeAllAtomically(oldPhone);
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), operator.tenantId(), operator.communityId(), Instant.now(),
                AuditEventService.DOMAIN_IDENTITY, AuditEventService.ACTOR_STAFF,
                operator.accountId(), operator.username(), null,
                "OWNER_ACCOUNT_UPDATED", null,
                "owner_account", ownerAccountId, null, null,
                AuditEventService.RESULT_SUCCESS, null, null,
                Map.of("fields", List.of("phone"))));
        OwnerAccountBrief brief = accountRepository
                .findBriefs(operator.tenantId(), List.of(ownerAccountId)).get(ownerAccountId);
        log.info("更新业主账号 operatorId={} ownerAccountId={} changedFields=[phone]",
                operator.accountId(), ownerAccountId);
        return toAccountResponse(account, brief);
    }

    /** 管理员重置业主密码（契约 POST /owner-accounts/{ownerAccountId}/reset-password），撤销全部会话（BR-005）。 */
    @Transactional
    public void resetOwnerPassword(UUID ownerAccountId, ResetPasswordRequest request) {
        InternalAccountPrincipal operator = currentInternalPrincipal();
        OwnerAccount account = accountRepository
                .findById(operator.tenantId(), ownerAccountId)
                .orElseThrow(() -> {
                    denied(operator.accountId(), "owner_account", ownerAccountId, "resetOwnerPassword");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在");
                });
        account.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        account.setUpdatedBy(operator.accountId());
        account.setUpdatedAt(Instant.now());
        accountRepository.update(account);
        sessionManager.revokeAll(account.getPhone());
        log.info("管理员重置业主密码 operatorId={} ownerAccountId={} phone={}",
                operator.accountId(), ownerAccountId, account.getPhone());
    }

    /** 停用业主账号（契约 POST /owner-accounts/{ownerAccountId}/disable），撤销全部会话（BR-005），幂等 204。 */
    @Transactional
    public void disableOwnerAccount(UUID ownerAccountId) {
        InternalAccountPrincipal operator = currentInternalPrincipal();
        OwnerAccount account = accountRepository
                .findById(operator.tenantId(), ownerAccountId)
                .orElseThrow(() -> {
                    denied(operator.accountId(), "owner_account", ownerAccountId, "disableOwnerAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在");
                });
        if (OwnerAccount.STATUS_ACTIVE.equals(account.getStatus())) {
            account.setStatus(OwnerAccount.STATUS_DISABLED);
            account.setUpdatedBy(operator.accountId());
            account.setUpdatedAt(Instant.now());
            accountRepository.update(account);
            sessionManager.revokeAll(account.getPhone());
            log.info("停用业主账号 operatorId={} ownerAccountId={} phone={}",
                    operator.accountId(), ownerAccountId, account.getPhone());
        }
    }

    /** 启用业主账号（契约 POST /owner-accounts/{ownerAccountId}/enable），幂等 204。 */
    @Transactional
    public void enableOwnerAccount(UUID ownerAccountId) {
        InternalAccountPrincipal operator = currentInternalPrincipal();
        OwnerAccount account = accountRepository
                .findById(operator.tenantId(), ownerAccountId)
                .orElseThrow(() -> {
                    denied(operator.accountId(), "owner_account", ownerAccountId, "enableOwnerAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在");
                });
        if (OwnerAccount.STATUS_DISABLED.equals(account.getStatus())) {
            account.setStatus(OwnerAccount.STATUS_ACTIVE);
            account.setUpdatedBy(operator.accountId());
            account.setUpdatedAt(Instant.now());
            accountRepository.update(account);
            log.info("启用业主账号 operatorId={} ownerAccountId={} phone={}",
                    operator.accountId(), ownerAccountId, account.getPhone());
        }
    }

    // ---------- 只读（M2-2 / M2-3 既有） ----------

    /** 23.b 资格持锁：与新会话写入处于同一事务，阻止停用与资格检查之间的竞态。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveOwner(UUID tenantId, UUID communityId, UUID ownerAccountId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("客服会话业主资格检查必须加入调用方事务");
        }
        return accountRepository.lockActiveForStaffConversation(tenantId, communityId, ownerAccountId);
    }

    /** 查询单个业主账号（契约 GET /owner-accounts/{ownerAccountId}）。 */
    @Transactional(readOnly = true)
    public OwnerAccountResponse getOwnerAccount(UUID ownerAccountId) {
        TenantContext ctx = requireContext();
        OwnerAccount account = accountRepository.findById(ctx.tenantId(), ownerAccountId)
                .orElseThrow(() -> {
                    denied(ctx.operatorId(), "owner_account", ownerAccountId, "getOwnerAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在");
                });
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
        Map<UUID, List<OwnerUnitQueryService.BoundUnit>> boundUnits = accounts.isEmpty() ? Map.of()
                : ownerUnitQueryService.listBoundUnitsByOwnerAccountIds(ctx.tenantId(),
                        accounts.stream().map(OwnerAccount::getId).toList());
        List<OwnerAccountResponse> items = accounts.stream()
                .map(a -> toAccountResponse(a, briefs.get(a.getId()),
                        boundUnits.getOrDefault(a.getId(), List.of())))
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

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, OwnerNotificationAccount> findAccounts(UUID tenantId, List<UUID> ownerAccountIds) {
        return findBriefs(tenantId, ownerAccountIds).values().stream().collect(
                java.util.stream.Collectors.toMap(OwnerAccountBrief::accountId,
                        brief -> new OwnerNotificationAccount(brief.accountId(), brief.contactName(), brief.status())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findAccountIdsByKeyword(UUID tenantId, String keyword) {
        return accountRepository.findIdsByKeyword(tenantId, keyword);
    }

    // ---------- owner_account 写（P003-M2-3 假设 2：importjob confirmImport 创建账号） ----------

    @Override
    @Transactional(readOnly = true)
    public Optional<OwnerAccountBrief> findByPhone(UUID tenantId, String phone) {
        return accountRepository.findByPhone(tenantId, phone)
                .map(a -> new OwnerAccountBrief(a.getId(), a.getContactId(), null, a.getPhone(), a.getStatus()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OwnerAccountBrief> findByContactId(UUID tenantId, UUID contactId) {
        return accountRepository.findByContactId(tenantId, contactId)
                .map(a -> new OwnerAccountBrief(a.getId(), a.getContactId(), null, a.getPhone(), a.getStatus()));
    }

    @Override
    @Transactional
    public OwnerAccountBrief createWithPlaceholderPassword(UUID tenantId, UUID communityId,
                                                           UUID contactId, String phone, UUID operatorId) {
        // 决策 8 兜底（确认路径，含联系人已停用账号）：联系人 1:1 账号 → 整批失败
        if (accountRepository.findByContactId(tenantId, contactId).isPresent()) {
            throw new BusinessException("CONTACT_ACCOUNT_EXISTS", HttpStatus.CONFLICT,
                    "导入确认失败：联系人已有业主账号（一个联系人最多一个业主账号，含停用）");
        }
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

    /**
     * 越权/对象不可达拒绝安全日志（TEST-SEC-002，M2 口径结构化日志，审计表 M8 落地）。
     * RLS 下越权访问与不存在同表现为 404，本日志只记录操作尝试，
     * 不泄露目标是否存在；targetId 始终写请求传入的 UUID。
     */
    private void denied(UUID operatorId, String targetType, UUID targetId, String action) {
        log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                operatorId, targetType, targetId, action);
    }

    /** 登录事务内注入种子上下文（仿 internalLogin 假设 1）：FORCE RLS 下未认证查询的唯一放行路径。 */
    private void injectSeedContext() {
        injectSeedConfig("app.tenant_id", seedTenantId.toString());
        injectSeedConfig("app.community_id", seedCommunityId.toString());
    }

    /** set_config 返回结果集，必须用 execute 而非 update（update 会抛"返回了不应返回的结果"）。 */
    private void injectSeedConfig(String name, String value) {
        jdbcTemplate.execute((ConnectionCallback<Void>) conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT set_config(?, ?, true)")) {
                ps.setString(1, name);
                ps.setString(2, value);
                ps.execute();
            }
            return null;
        });
    }

    /** OwnerMeResponse 组装（login/me 共用）：name 经 findBriefs，units 经 property.api（假设 3/11）。 */
    private OwnerMeResponse toMeResponse(OwnerAccountPrincipal principal) {
        OwnerAccountBrief brief = accountRepository
                .findBriefs(principal.tenantId(), List.of(principal.accountId()))
                .get(principal.accountId());
        String name = brief != null && brief.contactName() != null && !brief.contactName().isBlank()
                ? brief.contactName() : maskPhone(principal.phone());
        List<OwnerMeResponse.Unit> units = ownerUnitQueryService
                .listBoundUnits(principal.tenantId(), principal.accountId())
                .stream()
                .map(u -> new OwnerMeResponse.Unit(u.unitId(), u.unitName(), u.isPrimaryPayer()))
                .toList();
        return new OwnerMeResponse(principal.accountId(), name, principal.phone(), units);
    }

    /** 联系人姓名缺失兜底：脱敏手机号 138****1234（假设 11）。 */
    private static String maskPhone(String phone) {
        return phone != null && phone.length() == 11
                ? phone.replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2") : phone;
    }

    /** 限流判定：10 分钟窗口内连续失败 ≥5 次（滑动窗口，契约 429 RATE_LIMITED）。 */
    private boolean isRateLimited(String phone) {
        Instant now = Instant.now();
        Deque<Instant> window = failureWindow.get(phone);
        if (window == null) {
            return false;
        }
        while (!window.isEmpty()
                && window.peekFirst().isBefore(now.minusSeconds(FAILURE_WINDOW_SECONDS))) {
            window.removeFirst();
        }
        return window.size() >= FAILURE_THRESHOLD;
    }

    private void recordFailure(String phone) {
        Instant now = Instant.now();
        Deque<Instant> window = failureWindow.computeIfAbsent(phone, k -> new ArrayDeque<>());
        window.addLast(now);
        while (!window.isEmpty()
                && window.peekFirst().isBefore(now.minusSeconds(FAILURE_WINDOW_SECONDS))) {
            window.removeFirst();
        }
        log.info("业主登录失败 phone={} failures_in_window={}", phone, window.size());
        if (window.size() >= FAILURE_THRESHOLD) {
            log.warn("brute_force_suspected phone={} failures_in_window={}", phone, window.size());
        }
    }

    private void clearFailure(String phone) {
        failureWindow.remove(phone);
    }

    /** 当前业主认证主体（ownerMe 等业主端点）。 */
    private OwnerAccountPrincipal currentPrincipal() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof OwnerAccountPrincipal principal) {
            return principal;
        }
        throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
    }

    /** 当前内部账号操作员（业主账号管理写端点，BR-007：操作员必须是内部账号）。 */
    private InternalAccountPrincipal currentInternalPrincipal() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof InternalAccountPrincipal principal) {
            return principal;
        }
        throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
    }

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    private OwnerAccountResponse toAccountResponse(OwnerAccount account, OwnerAccountBrief brief) {
        return toAccountResponse(account, brief,
                ownerUnitQueryService.listBoundUnits(account.getTenantId(), account.getId()));
    }

    private OwnerAccountResponse toAccountResponse(
            OwnerAccount account, OwnerAccountBrief brief,
            List<OwnerUnitQueryService.BoundUnit> boundUnits) {
        List<OwnerAccountResponse.OwnerAccountBindingItem> units = boundUnits.stream()
                .map(unit -> toBindingItem(account, brief, unit))
                .toList();
        return new OwnerAccountResponse(
                account.getId(),
                account.getContactId(),
                brief != null && brief.contactName() != null ? brief.contactName() : "",
                account.getPhone(),
                account.getStatus(),
                units,
                Objects.toString(account.getVersion(), null));
    }

    private OwnerAccountResponse.OwnerAccountBindingItem toBindingItem(
            OwnerAccount account, OwnerAccountBrief brief, OwnerUnitQueryService.BoundUnit unit) {
        String ownerName = brief != null && brief.contactName() != null ? brief.contactName() : "";
        return new OwnerAccountResponse.OwnerAccountBindingItem(
                unit.bindingId(), unit.unitId(), unit.unitName(), account.getId(), ownerName,
                unit.isPrimaryPayer(),
                unit.effectiveFrom() == null ? null : unit.effectiveFrom().toString(),
                unit.effectiveTo() == null ? null : unit.effectiveTo().toString(),
                Long.toString(unit.version()));
    }
}
