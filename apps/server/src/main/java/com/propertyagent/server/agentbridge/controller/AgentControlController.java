package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.shared.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Agent 控制管理端点（M8-2：列表、暂停、恢复）。
 *
 * <p>安全上下文从 TenantContext.current() 获取（由 TenantSqlInterceptor/认证流程设置）。
 * 角色门禁在 SecurityConfig 中配置；对象级 scope 权限在应用服务层强制。</p>
 */
@RestController
@RequestMapping("/api/v1/agent-controls")
public class AgentControlController {

    private final AgentControlManagementService managementService;

    public AgentControlController(AgentControlManagementService managementService) {
        this.managementService = managementService;
    }

    @GetMapping
    public AgentControlManagementService.AgentControlPage listAgentControls(
            @RequestParam(required = false) ScopeType scopeType,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return managementService.list(scopeType, offset, limit);
    }

    @PostMapping("/pause")
    public AgentControlManagementService.AgentControlResponse pauseAgentControl(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PauseRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "缺少 Idempotency-Key");
        }
        return managementService.pause(
                request.scopeType().name(), request.scopeId(), request.reason(), idempotencyKey);
    }

    @PostMapping("/resume")
    public AgentControlManagementService.AgentControlResponse resumeAgentControl(
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody ResumeRequest request) {
        long version = parseIfMatch(ifMatch);
        return managementService.resume(
                request.scopeType().name(), request.scopeId(), request.reason(), version);
    }

    private long parseIfMatch(String ifMatch) {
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
        return version;
    }

    // ── Request DTOs ──

    public record PauseRequest(
            @NotNull ScopeType scopeType,
            @NotNull UUID scopeId,
            @NotBlank @Size(max = 500) String reason
    ) {}

    public record ResumeRequest(
            @NotNull ScopeType scopeType,
            @NotNull UUID scopeId,
            @NotBlank @Size(max = 500) String reason
    ) {}
}
