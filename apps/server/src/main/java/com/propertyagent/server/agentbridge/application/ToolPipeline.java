package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 门禁管线编排（Agent Spec §4.1 九步：白名单→参数→Tenant→状态→Control→风险→幂等→执行→审计）。
 *
 * <p>M8-1 Review follow-up round 2：
 * <ul>
 *   <li>写工具在真实 Spring 事务中执行，SUCCESS 审计通过 BEFORE_COMMIT</li>
 *   <li>REJECTED 使用 appendIsolated 后抛原异常</li>
 *   <li>executor 异常捕获后 appendIsolated TOOL_CALL FAILURE，再原样抛出</li>
 *   <li>不同 Idempotency-Key 产生不同 eventId；相同逻辑重放复用同一 eventId</li>
 *   <li>只读调用每次使用独立 callId</li>
 *   <li>删除 catch-and-ignore 模式</li>
 * </ul></p>
 */
@Component
public class ToolPipeline {

    private final ToolWhitelist toolWhitelist;
    private final Validator validator;
    private final ControlGate controlGate;
    private final IdempotentCommand idempotentCommand;
    private final ToolAuditLogger toolAuditLogger;
    private final JdbcTemplate jdbcTemplate;
    private final AuditEventService auditEventService;
    private final ApplicationEventPublisher eventPublisher;

    public ToolPipeline(ToolWhitelist toolWhitelist,
                        Validator validator,
                        ControlGate controlGate,
                        IdempotentCommand idempotentCommand,
                        ToolAuditLogger toolAuditLogger,
                        JdbcTemplate jdbcTemplate,
                        AuditEventService auditEventService,
                        ApplicationEventPublisher eventPublisher) {
        this.toolWhitelist = toolWhitelist;
        this.validator = validator;
        this.controlGate = controlGate;
        this.idempotentCommand = idempotentCommand;
        this.toolAuditLogger = toolAuditLogger;
        this.jdbcTemplate = jdbcTemplate;
        this.auditEventService = auditEventService;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 执行工具调用（只读，无幂等键）。
     */
    public Object run(ToolContext ctx, String toolName, Object request,
                      java.util.function.Supplier<Object> executor) {
        return run(ctx, toolName, request, null, null, executor);
    }

    /**
     * 执行工具调用（带幂等键和对话 ID）。
     *
     * <p>写工具在 @Transactional 中执行，使业务写和 SUCCESS 审计同事务。
     * REJECTED/FAILURE 使用 appendIsolated 确保审计不受外层回滚影响。</p>
     */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      String idempotencyKey, UUID conversationId,
                      java.util.function.Supplier<Object> executor) {

        // 1. 白名单校验
        ToolWhitelist.ToolSpec spec = toolWhitelist.get(toolName)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未知工具: " + toolName));

        // 1b. Agent 类型限制校验
        if (!spec.allowedAgentTypes().isEmpty() && !spec.allowedAgentTypes().contains(ctx.agentType())) {
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(),
                            "reason", "AGENT_TYPE_NOT_ALLOWED",
                            "agentType", ctx.agentType() != null ? ctx.agentType() : "null"));
            // REJECTED: appendIsolated（外层将抛异常回滚）
            UUID callId = generateCallId(ctx, toolName, idempotencyKey);
            appendToolAuditIsolated(ctx, toolName, spec.riskLevel(), callId, "REJECTED", "AGENT_TYPE_NOT_ALLOWED");
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "工具 " + toolName + " 不允许 Agent 类型 " + ctx.agentType() + " 调用");
        }

        // 2. Bean Validation 参数校验
        Set<ConstraintViolation<Object>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .reduce((a, b) -> a + "; " + b)
                    .orElse("参数校验失败");
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(), "reason", "INVALID_TOOL_ARGUMENT"));
            UUID callId = generateCallId(ctx, toolName, idempotencyKey);
            appendToolAuditIsolated(ctx, toolName, spec.riskLevel(), callId, "REJECTED", "INVALID_TOOL_ARGUMENT");
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, message);
        }

        // 3. 保存原上下文（用于 finally 恢复）
        org.springframework.security.core.Authentication originalAuth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        TenantContext originalTenant = TenantContext.current();

        try {
            // 3a. 绑定可信 TenantContext
            TenantContext.set(new TenantContext(ctx.tenantId(), ctx.communityId(), null));

            // 3b. 设置 RLS GUCs
            jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                    String.class, ctx.tenantId().toString());
            jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                    String.class, ctx.communityId() == null ? "" : ctx.communityId().toString());

            // 4. ControlGate（写工具需要校验对话状态）
            if (spec.writable() && conversationId != null) {
                controlGate.assertWritable(ctx, conversationId);
            }

            // 5. 幂等 + 执行
            if (spec.writable()) {
                if (idempotencyKey == null || idempotencyKey.isBlank()) {
                    throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, "写工具必须提供 Idempotency-Key");
                }
                String requestHash = IdempotentCommand.generateRequestHash(ctx.agentRunId(), toolName, request.toString());

                // 写工具：在当前 @Transactional 中执行
                try {
                    Object result = idempotentCommand.execute(ctx.tenantId(), idempotencyKey, requestHash, () -> {
                        Object r = executor.get();
                        toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                        return r;
                    });
                    // SUCCESS: 通过 ApplicationEventPublisher 发布，BEFORE_COMMIT 持久化
                    UUID callId = generateCallId(ctx, toolName, idempotencyKey);
                    eventPublisher.publishEvent(buildToolEvent(ctx, toolName, spec.riskLevel(),
                            callId, "SUCCESS", null));
                    return result;
                } catch (Exception ex) {
                    // FAILURE: appendIsolated（外层事务将回滚）
                    UUID callId = generateCallId(ctx, toolName, idempotencyKey);
                    appendToolAuditIsolated(ctx, toolName, spec.riskLevel(), callId, "FAILURE",
                            ex.getMessage() != null ? ex.getMessage().substring(0, Math.min(200, ex.getMessage().length())) : null);
                    throw ex;
                }
            }

            // 7. 只读工具：每次独立 callId
            UUID callId = UUID.randomUUID();
            try {
                Object result = executor.get();
                toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                eventPublisher.publishEvent(buildToolEvent(ctx, toolName, spec.riskLevel(),
                        callId, "SUCCESS", null));
                return result;
            } catch (Exception ex) {
                appendToolAuditIsolated(ctx, toolName, spec.riskLevel(), callId, "FAILURE",
                        ex.getMessage() != null ? ex.getMessage().substring(0, Math.min(200, ex.getMessage().length())) : null);
                throw ex;
            }
        } finally {
            // 恢复原 Authentication
            if (originalAuth != null) {
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(originalAuth);
            } else {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
            // 恢复原 TenantContext
            if (originalTenant != null) {
                TenantContext.set(originalTenant);
            } else {
                TenantContext.clear();
            }
        }
    }

    /**
     * 生成稳定 callId。
     * 写工具：agentRunId + toolName + scoped idempotency/request hash → UUID5。
     * 不同 Idempotency-Key 产生不同事件。
     * 只读调用不使用此方法（每次 UUID.randomUUID()）。
     */
    private UUID generateCallId(ToolContext ctx, String toolName, String idempotencyKey) {
        String seed = ctx.agentRunId() + ":" + toolName;
        if (idempotencyKey != null) {
            seed += ":" + idempotencyKey;
        }
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private OperationsEvent buildToolEvent(ToolContext ctx, String toolName, String riskLevel,
                                            UUID eventId, String result, String reason) {
        return new OperationsEvent(
                eventId,
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                ctx.agentRunId(), ctx.agentType(),
                null,
                "TOOL_CALL", riskLevel,
                "agent_tool",
                UUID.nameUUIDFromBytes(toolName.getBytes(StandardCharsets.UTF_8)),
                null, null,
                result, reason,
                ctx.correlationId(), null);
    }

    /**
     * appendIsolated：用于 REJECTED/FAILURE，确保审计不受外层事务回滚影响。
     */
    private void appendToolAuditIsolated(ToolContext ctx, String toolName, String riskLevel,
                                          UUID callId, String result, String reason) {
        auditEventService.appendIsolated(buildToolEvent(ctx, toolName, riskLevel, callId, result, reason));
    }
}
