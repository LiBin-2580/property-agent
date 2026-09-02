package com.propertyagent.server.agentbridge.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.agentbridge.AgentScopeConstants;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.domain.AgentControl;
import com.propertyagent.server.agentbridge.repository.AgentControlMapper;
import com.propertyagent.server.collection.api.CollectionControlQueryService;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * AgentControl 管理服务（M8-2：pause/resume/list）。
 *
 * <p>单 scope 单当前行；pause 幂等（通过 idempotency_record）；resume 需 If-Match 版本；
 * 只有真实状态变化才发布 AuditEvent。
 * 权限校验和目标校验在 Service 内部执行，不依赖 Controller。</p>
 */
@Service
public class AgentControlManagementService {

    private static final Logger log = LoggerFactory.getLogger(AgentControlManagementService.class);

    private final AgentControlMapper agentControlMapper;
    private final AgentControlPauseIdempotencyService pauseIdempotencyService;
    private final CurrentActorService currentActorService;
    private final OwnerAccountQueryService ownerAccountQueryService;
    private final ConversationContextQueryService conversationContextQueryService;
    private final CollectionControlQueryService collectionControlQueryService;
    private final InternalAccountQueryService internalAccountQueryService;
    private final ApplicationEventPublisher eventPublisher;

    public AgentControlManagementService(
            AgentControlMapper agentControlMapper,
            AgentControlPauseIdempotencyService pauseIdempotencyService,
            CurrentActorService currentActorService,
            OwnerAccountQueryService ownerAccountQueryService,
            ConversationContextQueryService conversationContextQueryService,
            CollectionControlQueryService collectionControlQueryService,
            InternalAccountQueryService internalAccountQueryService,
            ApplicationEventPublisher eventPublisher) {
        this.agentControlMapper = agentControlMapper;
        this.pauseIdempotencyService = pauseIdempotencyService;
        this.currentActorService = currentActorService;
        this.ownerAccountQueryService = ownerAccountQueryService;
        this.conversationContextQueryService = conversationContextQueryService;
        this.collectionControlQueryService = collectionControlQueryService;
        this.internalAccountQueryService = internalAccountQueryService;
        this.eventPublisher = eventPublisher;
    }

    // ── DTOs ──

    public record AgentControlResponse(
            UUID id, String scopeType, UUID scopeId, String scopeName,
            String state, String reason, String operatedBy, Instant operatedAt,
            long version
    ) {}

    public record AgentControlPage(long total, List<AgentControlResponse> items) {}

    // ── List ──

    @Transactional(readOnly = true)
    public AgentControlPage list(String scopeTypeFilter, long offset, int limit) {
        TenantContext ctx = requireTenantContext();
        CurrentActorService.InternalActor actor = requireActor();
        Set<String> allowed = allowedScopesFor(actor.roles());
        if (allowed.isEmpty()) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前角色无权查看控制列表");
        }

        // 构建过滤条件
        LambdaQueryWrapper<AgentControl> baseWrapper = new LambdaQueryWrapper<AgentControl>()
                .eq(AgentControl::getTenantId, ctx.tenantId())
                .eq(AgentControl::getCommunityId, ctx.communityId());

        // scopeType 过滤：指定时必须有权限，未指定时按 allowedScopes 过滤
        if (scopeTypeFilter != null && !scopeTypeFilter.isBlank()) {
            if (!allowed.contains(scopeTypeFilter)) {
                return new AgentControlPage(0, List.of());
            }
            baseWrapper.eq(AgentControl::getScopeType, scopeTypeFilter);
        } else {
            baseWrapper.in(AgentControl::getScopeType, allowed);
        }

        // Count query
        long total = agentControlMapper.selectCount(baseWrapper);
        if (total == 0) {
            return new AgentControlPage(0, List.of());
        }

        // Data query with stable sorting
        LambdaQueryWrapper<AgentControl> dataWrapper = baseWrapper.clone();
        dataWrapper.orderByDesc(AgentControl::getUpdatedAt)
                .orderByDesc(AgentControl::getId);

        List<AgentControl> rows = agentControlMapper.selectList(
                dataWrapper.last("LIMIT " + limit + " OFFSET " + offset));

        Map<UUID, String> scopeNames = resolveScopeNames(ctx, rows);
        Map<UUID, String> operatorNames = resolveOperatorNames(ctx.tenantId(), rows);

        List<AgentControlResponse> items = rows.stream()
                .map(c -> toResponse(c, scopeNames.get(c.getScopeId()), operatorNames.get(c.getOperatedBy())))
                .toList();

        return new AgentControlPage(total, items);
    }

    // ── Pause ──

    @Transactional
    public AgentControlResponse pause(String scopeType, UUID scopeId, String reason, String idempotencyKey) {
        TenantContext ctx = requireTenantContext();
        CurrentActorService.InternalActor actor = requireActor();
        validateScopeAccess(scopeType, actor.roles());
        validateTarget(ctx, scopeType, scopeId);

        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(scopeType, scopeId, reason);

        return pauseIdempotencyService.execute(ctx.tenantId(), idempotencyKey, requestHash, () -> {
            Instant now = Instant.now();

            // 1. 查当前 scope
            AgentControl existing = findByScope(ctx, scopeType, scopeId);

            // 2. 已 PAUSED：幂等返回，不修改、不审计（但仍完成幂等快照）
            if (existing != null && AgentControl.STATE_PAUSED.equals(existing.getState())) {
                String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
                String operatorName = resolveSingleOperatorName(ctx.tenantId(), existing.getOperatedBy());
                return toResponse(existing, scopeName, operatorName);
            }

            // 3. 已 ACTIVE：条件更新 ACTIVE→PAUSED
            if (existing != null && AgentControl.STATE_ACTIVE.equals(existing.getState())) {
                int updated = agentControlMapper.update(null,
                        new LambdaUpdateWrapper<AgentControl>()
                                .eq(AgentControl::getId, existing.getId())
                                .eq(AgentControl::getTenantId, ctx.tenantId())
                                .eq(AgentControl::getCommunityId, ctx.communityId())
                                .eq(AgentControl::getVersion, existing.getVersion())
                                .eq(AgentControl::getState, AgentControl.STATE_ACTIVE)
                                .set(AgentControl::getState, AgentControl.STATE_PAUSED)
                                .set(AgentControl::getReason, reason)
                                .set(AgentControl::getOperatedBy, actor.accountId())
                                .set(AgentControl::getOperatedAt, now)
                                .set(AgentControl::getUpdatedAt, now)
                                .set(AgentControl::getVersion, existing.getVersion() + 1));
                if (updated == 0) {
                    AgentControl latest = findByScope(ctx, scopeType, scopeId);
                    throw conflictException(latest);
                }
                AgentControl refreshed = findByScope(ctx, scopeType, scopeId);
                emitAudit(ctx, refreshed, AgentControl.STATE_ACTIVE, AgentControl.STATE_PAUSED,
                        reason, actor, scopeType);
                String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
                String operatorName = resolveSingleOperatorName(ctx.tenantId(), actor.accountId());
                return toResponse(refreshed, scopeName, operatorName);
            }

            // 4. 无行：原子插入 PAUSED
            AgentControl newControl = new AgentControl();
            newControl.setId(UUID.randomUUID());
            newControl.setTenantId(ctx.tenantId());
            newControl.setCommunityId(ctx.communityId());
            newControl.setScopeType(scopeType);
            newControl.setScopeId(scopeId);
            newControl.setState(AgentControl.STATE_PAUSED);
            newControl.setReason(reason);
            newControl.setOperatedBy(actor.accountId());
            newControl.setOperatedAt(now);
            newControl.setVersion(0L);
            newControl.setCreatedAt(now);
            newControl.setUpdatedAt(now);

            int inserted = agentControlMapper.insertPausedOnConflictDoNothing(newControl);
            if (inserted == 0) {
                // 并发插入：重新读取
                AgentControl concurrent = findByScope(ctx, scopeType, scopeId);
                if (concurrent != null && AgentControl.STATE_PAUSED.equals(concurrent.getState())) {
                    String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
                    String operatorName = resolveSingleOperatorName(ctx.tenantId(), concurrent.getOperatedBy());
                    return toResponse(concurrent, scopeName, operatorName);
                }
                // 已被其他请求 ACTIVE→PAUSED，重新走条件更新路径
                if (concurrent != null) {
                    int updated = agentControlMapper.update(null,
                            new LambdaUpdateWrapper<AgentControl>()
                                    .eq(AgentControl::getId, concurrent.getId())
                                    .eq(AgentControl::getTenantId, ctx.tenantId())
                                    .eq(AgentControl::getCommunityId, ctx.communityId())
                                    .eq(AgentControl::getVersion, concurrent.getVersion())
                                    .eq(AgentControl::getState, AgentControl.STATE_ACTIVE)
                                    .set(AgentControl::getState, AgentControl.STATE_PAUSED)
                                    .set(AgentControl::getReason, reason)
                                    .set(AgentControl::getOperatedBy, actor.accountId())
                                    .set(AgentControl::getOperatedAt, now)
                                    .set(AgentControl::getUpdatedAt, now)
                                    .set(AgentControl::getVersion, concurrent.getVersion() + 1));
                    if (updated == 0) {
                        throw conflictException(findByScope(ctx, scopeType, scopeId));
                    }
                    AgentControl refreshed = findByScope(ctx, scopeType, scopeId);
                    emitAudit(ctx, refreshed, AgentControl.STATE_ACTIVE, AgentControl.STATE_PAUSED,
                            reason, actor, scopeType);
                    String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
                    String operatorName = resolveSingleOperatorName(ctx.tenantId(), actor.accountId());
                    return toResponse(refreshed, scopeName, operatorName);
                }
                throw conflictException(null);
            }

            emitAudit(ctx, newControl, null, AgentControl.STATE_PAUSED, reason, actor, scopeType);
            String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
            String operatorName = resolveSingleOperatorName(ctx.tenantId(), actor.accountId());
            return toResponse(newControl, scopeName, operatorName);
        });
    }

    // ── Resume ──

    @Transactional
    public AgentControlResponse resume(String scopeType, UUID scopeId, String reason, long ifMatchVersion) {
        TenantContext ctx = requireTenantContext();
        CurrentActorService.InternalActor actor = requireActor();
        validateScopeAccess(scopeType, actor.roles());
        validateTarget(ctx, scopeType, scopeId);
        Instant now = Instant.now();

        AgentControl existing = findByScope(ctx, scopeType, scopeId);
        if (existing == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "控制项不存在");
        }

        if (existing.getVersion() != ifMatchVersion) {
            throw conflictException(existing);
        }

        // 已 ACTIVE：幂等返回，不改版本、不审计
        if (AgentControl.STATE_ACTIVE.equals(existing.getState())) {
            String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
            String operatorName = resolveSingleOperatorName(ctx.tenantId(), existing.getOperatedBy());
            return toResponse(existing, scopeName, operatorName);
        }

        // PAUSED：条件更新 PAUSED→ACTIVE
        int updated = agentControlMapper.update(null,
                new LambdaUpdateWrapper<AgentControl>()
                        .eq(AgentControl::getId, existing.getId())
                        .eq(AgentControl::getTenantId, ctx.tenantId())
                        .eq(AgentControl::getCommunityId, ctx.communityId())
                        .eq(AgentControl::getVersion, existing.getVersion())
                        .eq(AgentControl::getState, AgentControl.STATE_PAUSED)
                        .set(AgentControl::getState, AgentControl.STATE_ACTIVE)
                        .set(AgentControl::getReason, reason)
                        .set(AgentControl::getOperatedBy, actor.accountId())
                        .set(AgentControl::getOperatedAt, now)
                        .set(AgentControl::getUpdatedAt, now)
                        .set(AgentControl::getVersion, existing.getVersion() + 1));
        if (updated == 0) {
            throw conflictException(findByScope(ctx, scopeType, scopeId));
        }
        AgentControl refreshed = findByScope(ctx, scopeType, scopeId);
        emitAudit(ctx, refreshed, AgentControl.STATE_PAUSED, AgentControl.STATE_ACTIVE,
                reason, actor, scopeType);
        String scopeName = resolveSingleScopeName(ctx, scopeType, scopeId);
        String operatorName = resolveSingleOperatorName(ctx.tenantId(), actor.accountId());
        return toResponse(refreshed, scopeName, operatorName);
    }

    // ── Permission ──

    static Set<String> allowedScopesFor(List<String> roles) {
        if (roles == null) return Set.of();
        if (roles.contains("ROLE-001")) {
            return Set.of("AGENT", "OWNER", "CONVERSATION", "COLLECTION");
        }
        Set<String> scopes = new HashSet<>();
        if (roles.contains("ROLE-002")) scopes.add("CONVERSATION");
        if (roles.contains("ROLE-003")) scopes.add("COLLECTION");
        return Set.copyOf(scopes);
    }

    private void validateScopeAccess(String scopeType, List<String> roles) {
        Set<String> allowed = allowedScopesFor(roles);
        if (!allowed.contains(scopeType)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "当前角色无权操作 " + scopeType + " 范围");
        }
    }

    // ── Target Validation ──

    private void validateTarget(TenantContext ctx, String scopeType, UUID scopeId) {
        if (scopeId == null) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "scopeId 不能为空");
        }
        switch (scopeType) {
            case "AGENT" -> {
                if (!isValidAgentScope(scopeId)) {
                    throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "无效的 Agent scope");
                }
            }
            case "OWNER" -> {
                var briefs = ownerAccountQueryService.findBriefs(ctx.tenantId(), List.of(scopeId));
                if (!briefs.containsKey(scopeId)) {
                    throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主不存在");
                }
            }
            case "CONVERSATION" -> {
                var context = conversationContextQueryService.getContext(ctx.tenantId(), scopeId);
                if (context == null) {
                    throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                }
            }
            case "COLLECTION" -> {
                var names = collectionControlQueryService.findControlTargetNames(
                        ctx.tenantId(), ctx.communityId(), List.of(scopeId));
                if (!names.containsKey(scopeId)) {
                    throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "催缴任务不存在");
                }
            }
            default -> throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "无效的 scopeType: " + scopeType);
        }
    }

    private boolean isValidAgentScope(UUID scopeId) {
        return AgentScopeConstants.CUSTOMER_SERVICE.equals(scopeId)
                || AgentScopeConstants.WORK_ORDER.equals(scopeId)
                || AgentScopeConstants.COLLECTION.equals(scopeId);
    }

    // ── Helpers ──

    private TenantContext requireTenantContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证");
        }
        return ctx;
    }

    private CurrentActorService.InternalActor requireActor() {
        return currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证"));
    }

    private AgentControl findByScope(TenantContext ctx, String scopeType, UUID scopeId) {
        List<AgentControl> results = agentControlMapper.selectList(
                new LambdaQueryWrapper<AgentControl>()
                        .eq(AgentControl::getTenantId, ctx.tenantId())
                        .eq(AgentControl::getCommunityId, ctx.communityId())
                        .eq(AgentControl::getScopeType, scopeType)
                        .eq(AgentControl::getScopeId, scopeId)
                        .last("LIMIT 1"));
        return results.isEmpty() ? null : results.get(0);
    }

    private BusinessException conflictException(AgentControl current) {
        return new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                current != null ? "版本冲突，当前版本=" + current.getVersion() : "版本冲突");
    }

    // ── Audit ──

    private void emitAudit(TenantContext ctx, AgentControl control,
                           String fromState, String toState, String reason,
                           CurrentActorService.InternalActor actor, String scopeType) {
        String domain = resolveBusinessDomain(scopeType);
        String corrId = "ac-" + control.getId().toString().substring(0, 8);
        String scopeName = resolveSingleScopeName(ctx, scopeType, control.getScopeId());

        Map<String, Object> context = new HashMap<>();
        context.put("scopeType", scopeType);
        context.put("scopeId", control.getScopeId().toString());
        context.put("scopeName", scopeName != null ? scopeName : "");

        String action = AgentControl.STATE_PAUSED.equals(toState)
                ? "AGENT_CONTROL_PAUSED" : "AGENT_CONTROL_RESUMED";

        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                domain,
                AuditEventService.ACTOR_STAFF,
                actor.accountId(), actor.displayName(),
                "OWNER".equals(scopeType) ? control.getScopeId() : null,
                action, null,
                "agent_control", control.getId(),
                fromState, toState,
                AuditEventService.RESULT_SUCCESS,
                reason, corrId, context));
    }

    private static String resolveBusinessDomain(String scopeType) {
        return switch (scopeType) {
            case "CONVERSATION" -> AuditEventService.DOMAIN_CUSTOMER_SERVICE;
            case "COLLECTION" -> AuditEventService.DOMAIN_COLLECTION;
            case "AGENT", "OWNER" -> AuditEventService.DOMAIN_AGENT;
            default -> AuditEventService.DOMAIN_AGENT;
        };
    }

    // ── Response Assembly ──

    private AgentControlResponse toResponse(AgentControl c, String scopeName, String operatorName) {
        return new AgentControlResponse(
                c.getId(), c.getScopeType(), c.getScopeId(),
                scopeName != null ? scopeName : "",
                c.getState(), c.getReason(),
                operatorName != null ? operatorName : "",
                c.getOperatedAt(),
                c.getVersion());
    }

    private String resolveSingleScopeName(TenantContext ctx, String scopeType, UUID scopeId) {
        try {
            return switch (scopeType) {
                case "AGENT" -> {
                    if (AgentScopeConstants.CUSTOMER_SERVICE.equals(scopeId)) yield "客服 Agent";
                    if (AgentScopeConstants.WORK_ORDER.equals(scopeId)) yield "维修 Agent";
                    if (AgentScopeConstants.COLLECTION.equals(scopeId)) yield "财务追缴 Agent";
                    yield scopeId.toString().substring(0, 8);
                }
                case "OWNER" -> {
                    var briefs = ownerAccountQueryService.findBriefs(ctx.tenantId(), List.of(scopeId));
                    var brief = briefs.get(scopeId);
                    yield brief != null && brief.contactName() != null
                            ? brief.contactName() : scopeId.toString().substring(0, 8);
                }
                case "CONVERSATION" -> {
                    var names = conversationContextQueryService.findControlTargetNames(
                            ctx.tenantId(), List.of(scopeId));
                    yield names.getOrDefault(scopeId, "对话 " + scopeId.toString().substring(0, 8));
                }
                case "COLLECTION" -> {
                    var names = collectionControlQueryService.findControlTargetNames(
                            ctx.tenantId(), ctx.communityId(), List.of(scopeId));
                    yield names.getOrDefault(scopeId, "催缴 " + scopeId.toString().substring(0, 8));
                }
                default -> scopeId.toString().substring(0, 8);
            };
        } catch (Exception e) {
            log.warn("resolve_scope_name_failed scopeType={} scopeId={}", scopeType, scopeId, e);
            return scopeId.toString().substring(0, 8);
        }
    }

    private String resolveSingleOperatorName(UUID tenantId, UUID operatorId) {
        if (operatorId == null) return "";
        try {
            var names = internalAccountQueryService.findDisplayNames(tenantId, List.of(operatorId));
            return names.getOrDefault(operatorId, operatorId.toString().substring(0, 8));
        } catch (Exception e) {
            log.warn("resolve_operator_name_failed operatorId={}", operatorId, e);
            return operatorId.toString().substring(0, 8);
        }
    }

    private Map<UUID, String> resolveScopeNames(TenantContext ctx, List<AgentControl> rows) {
        Map<UUID, String> names = new HashMap<>();
        for (AgentControl c : rows) {
            String name = resolveSingleScopeName(ctx, c.getScopeType(), c.getScopeId());
            names.put(c.getScopeId(), name);
        }
        return names;
    }

    private Map<UUID, String> resolveOperatorNames(UUID tenantId, List<AgentControl> rows) {
        Set<UUID> operatorIds = rows.stream()
                .map(AgentControl::getOperatedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (operatorIds.isEmpty()) return Collections.emptyMap();
        try {
            return internalAccountQueryService.findDisplayNames(tenantId, operatorIds);
        } catch (Exception e) {
            log.warn("resolve_operator_names_failed tenantId={}", tenantId, e);
            return Collections.emptyMap();
        }
    }
}
