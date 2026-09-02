package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Set;
import java.util.UUID;

/**
 * Agent 控制管理端点（M8-2：列表、暂停、恢复）。
 *
 * <p>角色门禁在 SecurityConfig 中配置；对象级 scope 权限在应用服务层强制。</p>
 */
@RestController
@RequestMapping("/api/v1/agent-controls")
public class AgentControlController {

    private static final Set<String> ALLOWED_ROLES = Set.of("ROLE-001", "ROLE-002", "ROLE-003");

    private final AgentControlManagementService managementService;
    private final CurrentActorService currentActorService;

    public AgentControlController(AgentControlManagementService managementService,
                                   CurrentActorService currentActorService) {
        this.managementService = managementService;
        this.currentActorService = currentActorService;
    }

    @GetMapping
    public AgentControlManagementService.AgentControlPage listAgentControls(
            @RequestHeader("X-Tenant-Id") UUID tenantId,
            @RequestHeader("X-Community-Id") UUID communityId,
            @RequestParam(required = false) String scopeType,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {

        TenantContext ctx = new TenantContext(tenantId, communityId, null);
        validateScopeAccess(scopeType);
        return managementService.list(ctx, scopeType, offset, limit);
    }

    @PostMapping("/pause")
    public AgentControlManagementService.AgentControlResponse pauseAgentControl(
            @RequestHeader("X-Tenant-Id") UUID tenantId,
            @RequestHeader("X-Community-Id") UUID communityId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PauseRequest request) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "缺少 Idempotency-Key");
        }
        validateScopeAccess(request.scopeType);
        validateTarget(request.scopeType, request.scopeId, tenantId, communityId);

        TenantContext ctx = new TenantContext(tenantId, communityId, null);
        return managementService.pause(ctx, request.scopeType, request.scopeId,
                request.reason, idempotencyKey);
    }

    @PostMapping("/resume")
    public AgentControlManagementService.AgentControlResponse resumeAgentControl(
            @RequestHeader("X-Tenant-Id") UUID tenantId,
            @RequestHeader("X-Community-Id") UUID communityId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody ResumeRequest request) {

        if (ifMatch == null || ifMatch.isBlank()) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "缺少 If-Match 版本头");
        }
        long version;
        try {
            version = Long.parseLong(ifMatch.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "If-Match 格式错误");
        }
        if (version < 0) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "If-Match 不能为负数");
        }

        validateScopeAccess(request.scopeType);
        validateTarget(request.scopeType, request.scopeId, tenantId, communityId);

        TenantContext ctx = new TenantContext(tenantId, communityId, null);
        return managementService.resume(ctx, request.scopeType, request.scopeId,
                request.reason, version);
    }

    // ── 角色域权限 ──

    private void validateScopeAccess(String scopeType) {
        CurrentActorService.InternalActor actor = currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证"));

        Set<String> allowedScopes = allowedScopesFor(actor.roles());
        if (scopeType != null && !allowedScopes.contains(scopeType)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "当前角色无权操作 " + scopeType + " 范围");
        }
    }

    static Set<String> allowedScopesFor(java.util.List<String> roles) {
        if (roles == null) return Set.of();
        // ROLE-001 全域
        if (roles.contains("ROLE-001")) {
            return Set.of("AGENT", "OWNER", "CONVERSATION", "COLLECTION");
        }
        java.util.Set<String> scopes = new java.util.HashSet<>();
        if (roles.contains("ROLE-002")) scopes.add("CONVERSATION");
        if (roles.contains("ROLE-003")) scopes.add("COLLECTION");
        return Set.copyOf(scopes);
    }

    private void validateTarget(String scopeType, UUID scopeId, UUID tenantId, UUID communityId) {
        // AGENT scope：预置 UUID 白名单
        if ("AGENT".equals(scopeType)) {
            if (scopeId == null || !isValidAgentScope(scopeId)) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "无效的 Agent scope");
            }
            return;
        }
        // OWNER/CONVERSATION/COLLECTION：目标存在性由应用服务层验证
        if (scopeId == null) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "scopeId 不能为空");
        }
    }

    private boolean isValidAgentScope(UUID scopeId) {
        return com.propertyagent.server.agentbridge.AgentScopeConstants.CUSTOMER_SERVICE.equals(scopeId)
                || com.propertyagent.server.agentbridge.AgentScopeConstants.WORK_ORDER.equals(scopeId)
                || com.propertyagent.server.agentbridge.AgentScopeConstants.COLLECTION.equals(scopeId);
    }

    // ── Request DTOs ──

    public record PauseRequest(
            @NotBlank String scopeType,
            @NotNull UUID scopeId,
            @NotBlank @Size(max = 500) String reason
    ) {}

    public record ResumeRequest(
            @NotBlank String scopeType,
            @NotNull UUID scopeId,
            @NotBlank @Size(max = 500) String reason
    ) {}
}
