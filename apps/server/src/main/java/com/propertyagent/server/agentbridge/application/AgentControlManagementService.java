package com.propertyagent.server.agentbridge.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * AgentControl 管理服务（M8-2：pause/resume/list）。
 *
 * <p>单 scope 单当前行；pause 幂等；resume 需 If-Match 版本；
 * 只有真实状态变化才发布 AuditEvent。</p>
 */
@Service
public class AgentControlManagementService {

    private static final Logger log = LoggerFactory.getLogger(AgentControlManagementService.class);

    private final AgentControlMapper agentControlMapper;
    private final CurrentActorService currentActorService;
    private final OwnerAccountQueryService ownerAccountQueryService;
    private final ConversationContextQueryService conversationContextQueryService;
    private final CollectionControlQueryService collectionControlQueryService;
    private final InternalAccountQueryService internalAccountQueryService;
    private final ApplicationEventPublisher eventPublisher;

    public AgentControlManagementService(
            AgentControlMapper agentControlMapper,
            CurrentActorService currentActorService,
            OwnerAccountQueryService ownerAccountQueryService,
            ConversationContextQueryService conversationContextQueryService,
            CollectionControlQueryService collectionControlQueryService,
            InternalAccountQueryService internalAccountQueryService,
            ApplicationEventPublisher eventPublisher) {
        this.agentControlMapper = agentControlMapper;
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
    public AgentControlPage list(TenantContext ctx, String scopeTypeFilter, long offset, int limit) {
        // Count query (no ORDER BY to avoid PostgreSQL GROUP BY error)
        LambdaQueryWrapper<AgentControl> countWrapper = new LambdaQueryWrapper<AgentControl>()
                .eq(AgentControl::getTenantId, ctx.tenantId());
        if (scopeTypeFilter != null && !scopeTypeFilter.isBlank()) {
            countWrapper.eq(AgentControl::getScopeType, scopeTypeFilter);
        }
        long total = agentControlMapper.selectCount(countWrapper);
        if (total == 0) {
            return new AgentControlPage(0, List.of());
        }

        // Data query with stable sorting
        LambdaQueryWrapper<AgentControl> dataWrapper = new LambdaQueryWrapper<AgentControl>()
                .eq(AgentControl::getTenantId, ctx.tenantId());
        if (scopeTypeFilter != null && !scopeTypeFilter.isBlank()) {
            dataWrapper.eq(AgentControl::getScopeType, scopeTypeFilter);
        }
        dataWrapper.orderByDesc(AgentControl::getUpdatedAt)
                .orderByDesc(AgentControl::getId);

        List<AgentControl> rows = agentControlMapper.selectList(
                dataWrapper.last("LIMIT " + limit + " OFFSET " + offset));

        // 批量组装 scopeName 和 operatedBy display name
        Map<UUID, String> scopeNames = resolveScopeNames(ctx, rows);
        Map<UUID, String> operatorNames = resolveOperatorNames(ctx.tenantId(), rows);

        List<AgentControlResponse> items = rows.stream()
                .map(c -> toResponse(c, scopeNames.get(c.getScopeId()), operatorNames.get(c.getOperatedBy())))
                .toList();

        return new AgentControlPage(total, items);
    }

    // ── Pause ──

    @Transactional
    public AgentControlResponse pause(TenantContext ctx, String scopeType, UUID scopeId,
                                       String reason, String idempotencyKey) {
        Instant now = Instant.now();
        CurrentActorService.InternalActor actor = requireActor();

        // 1. 查当前 scope
        AgentControl existing = findByScope(ctx.tenantId(), ctx.communityId(), scopeType, scopeId);

        // 2. 已 PAUSED：幂等返回，不修改、不审计
        if (existing != null && AgentControl.STATE_PAUSED.equals(existing.getState())) {
            return toResponse(existing, null, actor.displayName());
        }

        // 3. 已 ACTIVE：条件更新 ACTIVE→PAUSED
        if (existing != null && AgentControl.STATE_ACTIVE.equals(existing.getState())) {
            int updated = agentControlMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AgentControl>()
                            .eq(AgentControl::getId, existing.getId())
                            .eq(AgentControl::getVersion, existing.getVersion())
                            .eq(AgentControl::getState, AgentControl.STATE_ACTIVE)
                            .set(AgentControl::getState, AgentControl.STATE_PAUSED)
                            .set(AgentControl::getReason, reason)
                            .set(AgentControl::getOperatedBy, actor.accountId())
                            .set(AgentControl::getOperatedAt, now)
                            .set(AgentControl::getUpdatedAt, now)
                            .set(AgentControl::getVersion, existing.getVersion() + 1));
            if (updated == 0) {
                // 并发冲突：重新读取最新并返回409
                AgentControl latest = findByScope(ctx.tenantId(), ctx.communityId(), scopeType, scopeId);
                throw conflictException("VERSION_CONFLICT", latest);
            }
            AgentControl refreshed = findByScope(ctx.tenantId(), ctx.communityId(), scopeType, scopeId);
            emitAudit(ctx, refreshed, AgentControl.STATE_ACTIVE, AgentControl.STATE_PAUSED,
                    reason, actor, scopeType);
            return toResponse(refreshed, null, actor.displayName());
        }

        // 4. 无行：插入 PAUSED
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
        agentControlMapper.insert(newControl);
        emitAudit(ctx, newControl, null, AgentControl.STATE_PAUSED, reason, actor, scopeType);
        return toResponse(newControl, null, actor.displayName());
    }

    // ── Resume ──

    @Transactional
    public AgentControlResponse resume(TenantContext ctx, String scopeType, UUID scopeId,
                                        String reason, long ifMatchVersion) {
        Instant now = Instant.now();
        CurrentActorService.InternalActor actor = requireActor();

        // 1. 查当前 scope
        AgentControl existing = findByScope(ctx.tenantId(), ctx.communityId(), scopeType, scopeId);
        if (existing == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "控制项不存在");
        }

        // 2. 版本检查
        if (existing.getVersion() != ifMatchVersion) {
            throw conflictException("VERSION_CONFLICT", existing);
        }

        // 3. 已 ACTIVE：幂等返回，不改版本、不审计
        if (AgentControl.STATE_ACTIVE.equals(existing.getState())) {
            return toResponse(existing, null, actor.displayName());
        }

        // 4. PAUSED：条件更新 PAUSED→ACTIVE
        int updated = agentControlMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AgentControl>()
                        .eq(AgentControl::getId, existing.getId())
                        .eq(AgentControl::getVersion, existing.getVersion())
                        .eq(AgentControl::getState, AgentControl.STATE_PAUSED)
                        .set(AgentControl::getState, AgentControl.STATE_ACTIVE)
                        .set(AgentControl::getReason, reason)
                        .set(AgentControl::getOperatedBy, actor.accountId())
                        .set(AgentControl::getOperatedAt, now)
                        .set(AgentControl::getUpdatedAt, now)
                        .set(AgentControl::getVersion, existing.getVersion() + 1));
        if (updated == 0) {
            AgentControl latest = findByScope(ctx.tenantId(), ctx.communityId(), scopeType, scopeId);
            throw conflictException("VERSION_CONFLICT", latest);
        }
        AgentControl refreshed = findByScope(ctx.tenantId(), ctx.communityId(), scopeType, scopeId);
        emitAudit(ctx, refreshed, AgentControl.STATE_PAUSED, AgentControl.STATE_ACTIVE,
                reason, actor, scopeType);
        return toResponse(refreshed, null, actor.displayName());
    }

    // ── Helpers ──

    private AgentControl findByScope(UUID tenantId, UUID communityId, String scopeType, UUID scopeId) {
        List<AgentControl> results = agentControlMapper.selectList(
                new LambdaQueryWrapper<AgentControl>()
                        .eq(AgentControl::getTenantId, tenantId)
                        .eq(AgentControl::getScopeType, scopeType)
                        .eq(AgentControl::getScopeId, scopeId)
                        .last("LIMIT 1"));
        return results.isEmpty() ? null : results.get(0);
    }

    private CurrentActorService.InternalActor requireActor() {
        return currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证"));
    }

    private BusinessException conflictException(String code, AgentControl current) {
        // 409 VERSION_CONFLICT 必须提供当前快照
        return new BusinessException(code, HttpStatus.CONFLICT,
                current != null ? "版本冲突，当前版本=" + current.getVersion() : "版本冲突");
    }

    private void emitAudit(TenantContext ctx, AgentControl control,
                           String fromState, String toState, String reason,
                           CurrentActorService.InternalActor actor, String scopeType) {
        String domain = resolveBusinessDomain(scopeType);
        String corrId = "ac-" + control.getId().toString().substring(0, 8);
        Map<String, Object> context = new java.util.HashMap<>();
        context.put("scopeType", scopeType);
        context.put("scopeId", control.getScopeId().toString());
        if (control.getScopeId() != null) {
            context.put("scopeName", "");
        }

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

    private AgentControlResponse toResponse(AgentControl c, String scopeName, String operatorName) {
        return new AgentControlResponse(
                c.getId(), c.getScopeType(), c.getScopeId(),
                scopeName != null ? scopeName : "",
                c.getState(), c.getReason(),
                operatorName != null ? operatorName : "",
                c.getOperatedAt(),
                c.getVersion());
    }

    private Map<UUID, String> resolveScopeNames(TenantContext ctx, List<AgentControl> rows) {
        Map<UUID, String> names = new HashMap<>();
        // AGENT scope：使用预置常量名称
        for (AgentControl c : rows) {
            if ("AGENT".equals(c.getScopeType())) {
                if (AgentScopeConstants.CUSTOMER_SERVICE.equals(c.getScopeId())) {
                    names.put(c.getScopeId(), "客服 Agent");
                } else if (AgentScopeConstants.WORK_ORDER.equals(c.getScopeId())) {
                    names.put(c.getScopeId(), "维修 Agent");
                } else if (AgentScopeConstants.COLLECTION.equals(c.getScopeId())) {
                    names.put(c.getScopeId(), "财务追缴 Agent");
                }
            }
        }

        // OWNER scope：批量查 OwnerAccountBrief
        List<UUID> ownerIds = rows.stream()
                .filter(c -> "OWNER".equals(c.getScopeType()))
                .map(AgentControl::getScopeId)
                .distinct().toList();
        if (!ownerIds.isEmpty()) {
            try {
                var briefs = ownerAccountQueryService.findBriefs(ctx.tenantId(), ownerIds);
                briefs.forEach((id, brief) -> names.put(id,
                        brief.contactName() != null ? brief.contactName() : id.toString().substring(0, 8)));
            } catch (Exception e) {
                log.warn("resolve_owner_scope_names_failed tenantId={}", ctx.tenantId(), e);
            }
        }

        // CONVERSATION scope
        List<UUID> convIds = rows.stream()
                .filter(c -> "CONVERSATION".equals(c.getScopeType()))
                .map(AgentControl::getScopeId)
                .distinct().toList();
        if (!convIds.isEmpty()) {
            try {
                names.putAll(conversationContextQueryService.findControlTargetNames(ctx.tenantId(), convIds));
            } catch (Exception e) {
                log.warn("resolve_conversation_scope_names_failed tenantId={}", ctx.tenantId(), e);
            }
        }

        // COLLECTION scope
        List<UUID> colIds = rows.stream()
                .filter(c -> "COLLECTION".equals(c.getScopeType()))
                .map(AgentControl::getScopeId)
                .distinct().toList();
        if (!colIds.isEmpty()) {
            try {
                names.putAll(collectionControlQueryService.findControlTargetNames(
                        ctx.tenantId(), ctx.communityId(), colIds));
            } catch (Exception e) {
                log.warn("resolve_collection_scope_names_failed tenantId={}", ctx.tenantId(), e);
            }
        }

        return names;
    }

    private Map<UUID, String> resolveOperatorNames(UUID tenantId, List<AgentControl> rows) {
        Set<UUID> operatorIds = rows.stream()
                .map(AgentControl::getOperatedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (operatorIds.isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            return internalAccountQueryService.findDisplayNames(tenantId, operatorIds);
        } catch (Exception e) {
            log.warn("resolve_operator_names_failed tenantId={}", tenantId, e);
            return Collections.emptyMap();
        }
    }
}
