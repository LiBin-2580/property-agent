package com.propertyagent.server.identity.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.ExceptionCaseAssigneeEligibilityPort;
import com.propertyagent.server.operations.api.StaffDashboardRoleEligibilityPort;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.identity.domain.InternalAccount;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.identity.dto.InternalAccountCreateRequest;
import com.propertyagent.server.identity.dto.InternalAccountPage;
import com.propertyagent.server.identity.dto.InternalAccountResponse;
import com.propertyagent.server.identity.dto.InternalAccountUpdateRequest;
import com.propertyagent.server.identity.dto.InternalLoginRequest;
import com.propertyagent.server.identity.dto.InternalMeResponse;
import com.propertyagent.server.identity.dto.PasswordChangeRequest;
import com.propertyagent.server.identity.dto.ResetPasswordRequest;
import com.propertyagent.server.identity.repository.InternalAccountRepository;
import com.propertyagent.server.identity.session.InternalSessionManager;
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

import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内部账号应用服务（P003-M2-1 实现注记 1~5）。
 *
 * <p>登录在事务内先以种子上下文执行 {@code set_config}（假设 1），之后所有查询
 * 走 FORCE RLS + 显式租户条件双保险；认证身份为 {@link InternalAccountPrincipal}，
 * 存于服务端 Session（ADR-012）；停用/重置密码撤销全部会话（BR-005）。</p>
 */
@Service
public class InternalAccountApplicationService
        implements InternalAccountQueryService,
                ExceptionCaseAssigneeEligibilityPort,
                StaffDashboardRoleEligibilityPort {

    private static final Logger log = LoggerFactory.getLogger(InternalAccountApplicationService.class);

    /** 内部账号可分配角色（ROLE-005 属业主体系，应用层校验，BR-007）。 */
    private static final Set<String> INTERNAL_ROLES =
            Set.of("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004");

    private static final int FAILURE_WINDOW_SECONDS = 600;
    private static final int FAILURE_THRESHOLD = 5;

    private final InternalAccountRepository accountRepository;
    private final InternalSessionManager sessionManager;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final AuditEventService auditEventService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    private final UUID seedTenantId;
    private final UUID seedCommunityId;

    /** 登录失败滑动计数（实现注记 2）：username -> 最近失败时间。 */
    private final Map<String, Deque<Instant>> failureWindow = new ConcurrentHashMap<>();

    public InternalAccountApplicationService(
            InternalAccountRepository accountRepository,
            InternalSessionManager sessionManager,
            PasswordEncoder passwordEncoder,
            JdbcTemplate jdbcTemplate,
            AuditEventService auditEventService,
            org.springframework.context.ApplicationEventPublisher eventPublisher,
            @Value("${app.seed.tenant-id}") UUID seedTenantId,
            @Value("${app.seed.community-id}") UUID seedCommunityId) {
        this.accountRepository = accountRepository;
        this.sessionManager = sessionManager;
        this.passwordEncoder = passwordEncoder;
        this.jdbcTemplate = jdbcTemplate;
        this.auditEventService = auditEventService;
        this.eventPublisher = eventPublisher;
        this.seedTenantId = seedTenantId;
        this.seedCommunityId = seedCommunityId;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> findDisplayNames(UUID tenantId, java.util.Collection<UUID> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Map.of();
        }
        return accountRepository.findDisplayNames(tenantId, accountIds.stream().distinct().toList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findActiveRolesInScope(UUID tenantId, UUID communityId, UUID accountId) {
        return accountRepository.findById(tenantId, accountId)
                .filter(account -> communityId.equals(account.getCommunityId())
                        && InternalAccount.STATUS_ACTIVE.equals(account.getStatus()))
                .map(account -> accountRepository.findEffectiveRoles(tenantId, account.getId()))
                .orElseGet(List::of);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActiveRole(UUID tenantId, UUID communityId, UUID accountId, String role) {
        return role != null
                && findActiveRolesInScope(tenantId, communityId, accountId).contains(role);
    }

    /**
     * P016-B02-C05 转派资格：同 Tenant/Community 下 ACTIVE 且具有 ROLE-001 的内部账号。
     *
     * <p>账号在当前范围不可见（未知或跨域）返回 UNKNOWN；可见但停用或无 ROLE-001 返回 INELIGIBLE。
     * 依赖调用方事务内已设置租户上下文（RLS 生效）。</p>
     */
    @Override
    @Transactional(readOnly = true)
    public AssigneeStatus evaluate(UUID tenantId, UUID communityId, UUID actorId) {
        if (tenantId == null || communityId == null || actorId == null) {
            return AssigneeStatus.UNKNOWN;
        }
        List<String> statuses = jdbcTemplate.queryForList(
                "SELECT status FROM internal_account WHERE tenant_id = ? AND community_id = ? AND id = ?",
                String.class, tenantId, communityId, actorId);
        if (statuses.isEmpty()) {
            return AssigneeStatus.UNKNOWN;
        }
        if (!InternalAccount.STATUS_ACTIVE.equals(statuses.get(0))) {
            return AssigneeStatus.INELIGIBLE;
        }
        List<String> roles = accountRepository.findEffectiveRoles(tenantId, actorId);
        return roles.contains("ROLE-001") ? AssigneeStatus.ELIGIBLE : AssigneeStatus.INELIGIBLE;
    }

    /** 内部账号登录（契约 POST /auth/internal/login）。 */
    @Transactional
    public InternalMeResponse login(InternalLoginRequest request, HttpServletRequest servletRequest) {
        injectSeedContext();
        if (isRateLimited(request.username())) {
            // 10 分钟窗口内连续失败 ≥5 次进入限流（契约 429 RATE_LIMITED）；
            // 限流期间不再记录失败（窗口自然滑动过期后恢复）
            throw new BusinessException("RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS,
                    "登录尝试过于频繁，请稍后重试");
        }
        InternalAccount account = accountRepository.findByUsername(seedTenantId, request.username())
                .orElse(null);
        boolean valid = account != null
                && InternalAccount.STATUS_ACTIVE.equals(account.getStatus())
                && passwordEncoder.matches(request.password(), account.getPasswordHash());
        if (!valid) {
            recordFailure(request.username());
            // appendIsolated：外层即将抛异常回滚，审计必须在独立事务中持久化
            // 未知用户名使用稳定脱敏 subject key（不使用无意义随机 object ID）
            UUID subjectKey = account != null ? account.getId()
                    : UUID.nameUUIDFromBytes(("unknown:" + request.username()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            auditEventService.appendIsolated(new OperationsEvent(
                    UUID.randomUUID(),
                    seedTenantId, seedCommunityId,
                    Instant.now(),
                    AuditEventService.DOMAIN_SECURITY,
                    AuditEventService.ACTOR_STAFF,
                    account != null ? account.getId() : null,
                    request.username(),
                    subjectKey,
                    "LOGIN_FAILED", null,
                    "internal_account", subjectKey,
                    null, null,
                    AuditEventService.RESULT_FAILURE,
                    "账号或密码错误", null, null));
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "账号或密码错误");
        }
        clearFailure(request.username());

        // 登录成功审计（同事务，通过 BEFORE_COMMIT 持久化）
        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                seedTenantId, seedCommunityId,
                Instant.now(),
                AuditEventService.DOMAIN_IDENTITY,
                AuditEventService.ACTOR_STAFF,
                account.getId(), account.getUsername(),
                null, "LOGIN_SUCCEEDED", null,
                "internal_account", account.getId(),
                null, null,
                AuditEventService.RESULT_SUCCESS,
                null, null, null));

        List<String> roles = accountRepository.findEffectiveRoles(seedTenantId, account.getId());
        InternalAccountPrincipal principal = new InternalAccountPrincipal(
                account.getId(), account.getUsername(), account.getDisplayName(),
                seedTenantId, seedCommunityId, communityName(seedCommunityId), roles);
        List<GrantedAuthority> authorities = roles.stream()
                .map(SimpleGrantedAuthority::new)
                .map(GrantedAuthority.class::cast)
                .toList();
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(principal, null, authorities);
        // 可信租户上下文写入 details（TenantContext 约定，System Design §6.2）：
        // 后续请求经 TenantSqlInterceptor 读取并注入 RLS 事务局部变量；
        // operatorId 供审计字段（created_by/updated_by）使用（P003-M2-2）
        authentication.setDetails(new TenantContext(seedTenantId, seedCommunityId, account.getId()));

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        servletRequest.getSession(true).setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        log.info("内部账号登录成功 accountId={} username={} tenantId={} roles={}",
                account.getId(), account.getUsername(), seedTenantId, roles);
        return toMeResponse(principal);
    }

    /** 内部账号登出（契约 POST /auth/internal/logout）。 */
    public void logout(HttpServletRequest servletRequest) {
        SecurityContextHolder.clearContext();
        if (servletRequest.getSession(false) != null) {
            servletRequest.getSession(false).invalidate();
        }
        log.info("内部账号登出");
    }

    /** 当前内部账号信息（契约 GET /auth/internal/me）。 */
    public InternalMeResponse me() {
        InternalAccountPrincipal principal = currentPrincipal();
        return toMeResponse(principal);
    }

    /** 本人修改密码（契约 POST /auth/internal/password），成功后撤销其他会话（BR-005）。 */
    @Transactional
    public void changeOwnPassword(PasswordChangeRequest request, HttpServletRequest servletRequest) {
        InternalAccountPrincipal principal = currentPrincipal();
        InternalAccount account = accountRepository
                .findById(principal.tenantId(), principal.accountId())
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账号不存在"));
        if (!passwordEncoder.matches(request.oldPassword(), account.getPasswordHash())) {
            throw new BusinessException("INVALID_OLD_PASSWORD", HttpStatus.BAD_REQUEST, "旧密码错误");
        }
        account.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        account.setUpdatedAt(Instant.now());
        accountRepository.update(account);

        String sessionId = servletRequest.getSession(false) != null
                ? servletRequest.getSession(false).getId() : null;
        sessionManager.revokeOthersAtomically(principal.username(), sessionId);
        appendAccountAudit(principal, principal.accountId(), "INTERNAL_PASSWORD_CHANGED",
                null, null, Map.of());
        log.info("内部账号修改密码 accountId={} username={}", principal.accountId(), principal.username());
    }

    /** 管理员重置密码（契约 POST /admin/accounts/{id}/reset-password），撤销全部会话（BR-005）。 */
    @Transactional
    public void resetInternalPassword(UUID accountId, ResetPasswordRequest request) {
        InternalAccountPrincipal operator = currentPrincipal();
        InternalAccount account = accountRepository
                .findById(operator.tenantId(), accountId)
                .orElseThrow(() -> {
                    deniedMutation(operator, accountId, "resetInternalPassword");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账号不存在");
                });
        account.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        account.setUpdatedAt(Instant.now());
        accountRepository.update(account);
        sessionManager.revokeAllAtomically(account.getUsername());
        appendAccountAudit(operator, account.getId(), "INTERNAL_PASSWORD_RESET", null, null, Map.of());
        log.info("管理员重置密码 operatorId={} accountId={} username={}",
                operator.accountId(), accountId, account.getUsername());
    }

    /** 创建内部账号（契约 POST /admin/accounts），初始密码由管理员设置（FR-ADM-001）。 */
    @Transactional
    public InternalAccountResponse createInternalAccount(InternalAccountCreateRequest request) {
        InternalAccountPrincipal operator = currentPrincipal();
        if (accountRepository.findByUsername(operator.tenantId(), request.username()).isPresent()) {
            throw new BusinessException("DUPLICATE_KEY", HttpStatus.CONFLICT, "用户名已存在");
        }
        List<String> roles = validateRoles(request.roles());

        InternalAccount account = new InternalAccount();
        account.setId(UUID.randomUUID());
        account.setTenantId(operator.tenantId());
        account.setCommunityId(operator.communityId());
        account.setUsername(request.username());
        account.setDisplayName(request.displayName());
        account.setPhone(request.phone());
        account.setPasswordHash(passwordEncoder.encode(request.password()));
        account.setStatus(InternalAccount.STATUS_ACTIVE);
        account.setVersion(0L);
        account.setCreatedBy(operator.accountId());
        account.setCreatedAt(Instant.now());
        account.setUpdatedBy(operator.accountId());
        account.setUpdatedAt(Instant.now());
        accountRepository.insert(account);
        accountRepository.insertAssignments(operator.tenantId(), account.getId(), roles, Instant.now());

        appendAccountAudit(operator, account.getId(), "INTERNAL_ACCOUNT_CREATED", null, null,
                Map.of("changedFields", List.of("username", "displayName", "phone"),
                        "rolesAdded", roles));

        log.info("创建内部账号 operatorId={} accountId={} username={} roles={}",
                operator.accountId(), account.getId(), account.getUsername(), roles);
        return toAccountResponse(account, roles);
    }

    /** 查询单个内部账号（契约 GET /admin/accounts/{id}）。 */
    @Transactional(readOnly = true)
    public InternalAccountResponse getInternalAccount(UUID accountId) {
        InternalAccountPrincipal operator = currentPrincipal();
        InternalAccount account = accountRepository
                .findById(operator.tenantId(), accountId)
                .orElseThrow(() -> {
                    denied(operator.accountId(), "internal_account", accountId, "getInternalAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账号不存在");
                });
        return toAccountResponse(account,
                accountRepository.findEffectiveRoles(operator.tenantId(), accountId));
    }

    /** 分页查询内部账号（契约 GET /admin/accounts）。 */
    @Transactional(readOnly = true)
    public InternalAccountPage listInternalAccounts(String role, String status, String sort,
                                                    long offset, int limit) {
        InternalAccountPrincipal operator = currentPrincipal();
        List<InternalAccount> accounts =
                accountRepository.list(operator.tenantId(), role, status, sort, offset, limit);
        long total = accountRepository.count(operator.tenantId(), role, status);
        List<InternalAccountResponse> items = accounts.stream()
                .map(a -> toAccountResponse(a,
                        accountRepository.findEffectiveRoles(operator.tenantId(), a.getId())))
                .toList();
        return new InternalAccountPage(offset, limit, total, items);
    }

    /** 更新内部账号（契约 PUT /admin/accounts/{id}），角色差量替换（实现注记 4）。 */
    @Transactional
    public InternalAccountResponse updateInternalAccount(UUID accountId, InternalAccountUpdateRequest request) {
        InternalAccountPrincipal operator = currentPrincipal();
        InternalAccount account = accountRepository
                .findById(operator.tenantId(), accountId)
                .orElseThrow(() -> {
                    deniedMutation(operator, accountId, "updateInternalAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账号不存在");
                });

        if (request.version() != null && !request.version().isBlank()) {
            long expected = Long.parseLong(request.version());
            if (account.getVersion() == null || account.getVersion() != expected) {
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
            }
        }

        String previousDisplayName = account.getDisplayName();
        account.setDisplayName(request.displayName());
        account.setUpdatedBy(operator.accountId());
        account.setUpdatedAt(Instant.now());

        List<String> newRoles = null;
        List<String> rolesAdded = List.of();
        List<String> rolesRemoved = List.of();
        if (request.roles() != null) {
            List<String> validatedRoles = validateRoles(request.roles());
            newRoles = validatedRoles;
            List<String> currentRoles =
                    accountRepository.findEffectiveRoles(operator.tenantId(), accountId);
            rolesRemoved = currentRoles.stream().filter(r -> !validatedRoles.contains(r)).toList();
            rolesAdded = validatedRoles.stream().filter(r -> !currentRoles.contains(r)).toList();
            accountRepository.endEffectiveAssignments(operator.tenantId(), accountId, rolesRemoved, Instant.now());
            accountRepository.insertAssignments(operator.tenantId(), accountId, rolesAdded, Instant.now());
        }
        int updated = accountRepository.update(account);
        if (updated == 0) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "版本冲突，请刷新后重试");
        }
        List<String> effectiveRoles = newRoles != null ? newRoles
                : accountRepository.findEffectiveRoles(operator.tenantId(), accountId);
        List<String> changedFields = new ArrayList<>();
        if (!Objects.equals(previousDisplayName, account.getDisplayName())) {
            changedFields.add("displayName");
        }
        Map<String, Object> auditContext = new HashMap<>();
        auditContext.put("changedFields", changedFields);
        if (!rolesAdded.isEmpty()) auditContext.put("rolesAdded", rolesAdded);
        if (!rolesRemoved.isEmpty()) auditContext.put("rolesRemoved", rolesRemoved);
        appendAccountAudit(operator, account.getId(), "INTERNAL_ACCOUNT_UPDATED", null, null, auditContext);
        log.info("更新内部账号 operatorId={} accountId={} username={} roles={}",
                operator.accountId(), accountId, account.getUsername(), effectiveRoles);
        return toAccountResponse(account, effectiveRoles);
    }

    /** 停用内部账号（契约 POST /admin/accounts/{id}/disable），撤销全部会话（BR-005）。 */
    @Transactional
    public void disableInternalAccount(UUID accountId) {
        InternalAccountPrincipal operator = currentPrincipal();
        InternalAccount account = accountRepository
                .findById(operator.tenantId(), accountId)
                .orElseThrow(() -> {
                    deniedMutation(operator, accountId, "disableInternalAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账号不存在");
                });
        if (InternalAccount.STATUS_ACTIVE.equals(account.getStatus())) {
            String previousStatus = account.getStatus();
            account.setStatus(InternalAccount.STATUS_DISABLED);
            account.setUpdatedBy(operator.accountId());
            account.setUpdatedAt(Instant.now());
            accountRepository.update(account);
            sessionManager.revokeAllAtomically(account.getUsername());
            appendAccountAudit(operator, account.getId(), "INTERNAL_ACCOUNT_DISABLED",
                    previousStatus, account.getStatus(), Map.of());
            log.info("停用内部账号 operatorId={} accountId={} username={}",
                    operator.accountId(), accountId, account.getUsername());
        }
    }

    /** 启用内部账号（契约 POST /admin/accounts/{id}/enable）。 */
    @Transactional
    public void enableInternalAccount(UUID accountId) {
        InternalAccountPrincipal operator = currentPrincipal();
        InternalAccount account = accountRepository
                .findById(operator.tenantId(), accountId)
                .orElseThrow(() -> {
                    deniedMutation(operator, accountId, "enableInternalAccount");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账号不存在");
                });
        if (InternalAccount.STATUS_DISABLED.equals(account.getStatus())) {
            String previousStatus = account.getStatus();
            account.setStatus(InternalAccount.STATUS_ACTIVE);
            account.setUpdatedBy(operator.accountId());
            account.setUpdatedAt(Instant.now());
            accountRepository.update(account);
            appendAccountAudit(operator, account.getId(), "INTERNAL_ACCOUNT_ENABLED",
                    previousStatus, account.getStatus(), Map.of());
            log.info("启用内部账号 operatorId={} accountId={} username={}",
                    operator.accountId(), accountId, account.getUsername());
        }
    }

    // ---------- 私有辅助 ----------

    /**
     * 越权/对象不可达拒绝安全日志（TEST-SEC-001，M2 口径结构化日志，审计表 M8 落地）。
     * RLS 下越权访问与不存在同表现为 404，本日志只记录操作尝试，
     * 不泄露目标是否存在；targetId 始终写请求传入的 UUID。
     */
    private void denied(UUID operatorId, String targetType, UUID targetId, String action) {
        log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                operatorId, targetType, targetId, action);
    }

    private void deniedMutation(InternalAccountPrincipal operator, UUID targetId, String operationId) {
        denied(operator.accountId(), "internal_account", targetId, operationId);
        appendRejectedAccountMutation(operator, operationId);
    }

    private void appendRejectedAccountMutation(InternalAccountPrincipal operator, String operationId) {
        auditEventService.appendIsolated(new OperationsEvent(
                UUID.randomUUID(), operator.tenantId(), operator.communityId(), Instant.now(),
                AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                operator.accountId(), operator.username(), operator.accountId(),
                "INTERNAL_ACCOUNT_MUTATION_REJECTED", null,
                "internal_account_management", operator.communityId(),
                null, null, AuditEventService.RESULT_REJECTED,
                null, null, Map.of("operationId", operationId)));
    }

    private void appendAccountAudit(InternalAccountPrincipal operator, UUID accountId, String action,
                                    String fromState, String toState, Map<String, Object> context) {
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), operator.tenantId(), operator.communityId(), Instant.now(),
                AuditEventService.DOMAIN_IDENTITY, AuditEventService.ACTOR_STAFF,
                operator.accountId(), operator.username(), accountId, action, null,
                "internal_account", accountId, fromState, toState,
                AuditEventService.RESULT_SUCCESS, null, null, context));
    }

    /** 登录事务内注入种子上下文（假设 1）：FORCE RLS 下未认证查询的唯一放行路径。 */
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

    private String communityName(UUID communityId) {
        List<String> names = jdbcTemplate.queryForList(
                "SELECT name FROM community WHERE id = ? AND tenant_id = ?",
                String.class, communityId, seedTenantId);
        return names.isEmpty() ? null : names.get(0);
    }

    /** 限流判定：10 分钟窗口内连续失败 ≥5 次（滑动窗口，契约 429 RATE_LIMITED）。 */
    private boolean isRateLimited(String username) {
        Instant now = Instant.now();
        Deque<Instant> window = failureWindow.get(username);
        if (window == null) {
            return false;
        }
        while (!window.isEmpty()
                && window.peekFirst().isBefore(now.minusSeconds(FAILURE_WINDOW_SECONDS))) {
            window.removeFirst();
        }
        return window.size() >= FAILURE_THRESHOLD;
    }

    private void recordFailure(String username) {        Instant now = Instant.now();
        Deque<Instant> window = failureWindow.computeIfAbsent(username, k -> new ArrayDeque<>());
        window.addLast(now);
        while (!window.isEmpty()
                && window.peekFirst().isBefore(now.minusSeconds(FAILURE_WINDOW_SECONDS))) {
            window.removeFirst();
        }
        log.info("内部账号登录失败 username={} failures_in_window={}",
                username, window.size());
        if (window.size() >= FAILURE_THRESHOLD) {
            log.warn("brute_force_suspected username={} failures_in_window={}",
                    username, window.size());
        }
    }

    private void clearFailure(String username) {
        failureWindow.remove(username);
    }

    private List<String> validateRoles(List<String> roles) {
        LinkedHashSet<String> validated = new LinkedHashSet<>();
        for (String role : roles) {
            if (!INTERNAL_ROLES.contains(role)) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "非法角色：" + role + "（内部账号仅限 ROLE-001~004）");
            }
            validated.add(role);
        }
        return List.copyOf(validated);
    }

    private InternalAccountPrincipal currentPrincipal() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof InternalAccountPrincipal principal) {
            return principal;
        }
        throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
    }

    private InternalMeResponse toMeResponse(InternalAccountPrincipal principal) {
        return new InternalMeResponse(
                principal.accountId(),
                principal.username(),
                principal.displayName(),
                principal.roles(),
                principal.tenantId(),
                principal.communityId(),
                principal.communityName());
    }

    private InternalAccountResponse toAccountResponse(InternalAccount account, List<String> roles) {
        return new InternalAccountResponse(
                account.getId(),
                account.getUsername(),
                account.getDisplayName(),
                account.getPhone(),
                account.getStatus(),
                roles,
                account.getCreatedAt(),
                Objects.toString(account.getVersion(), null));
    }
}
