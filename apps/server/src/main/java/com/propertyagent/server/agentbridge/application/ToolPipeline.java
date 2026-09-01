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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 门禁管线编排（Agent Spec §4.1 九步）。
 *
 * <p>M8-1b 审计闭环：
 * <ul>
 *   <li>统一异常出口：ControlGate/参数校验/幂等/执行全部进入 try-catch</li>
 *   <li>BusinessException → REJECTED；非业务异常 → FAILURE；正常 → SUCCESS</li>
 *   <li>每次调用最多产生一条审计事件</li>
 *   <li>callId 使用 SHA-256 派生，不使用 UUID.nameUUIDFromBytes (MD5)</li>
 *   <li>原始 Idempotency-Key 不写入审计</li>
 *   <li>objectType/objectId 来自 AuditTarget，无目标时退回到 agentRunId</li>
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

    /** 只读工具入口（无审计目标）。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, null, null, null, executor);
    }

    /** 只读工具入口（带审计目标）。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      AuditTarget auditTarget,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, null, null, auditTarget, executor);
    }

    /** 写工具入口（带幂等键、对话 ID 和审计目标）。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      String idempotencyKey, UUID conversationId,
                      AuditTarget auditTarget,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, conversationId, auditTarget, executor);
    }

    /** 向后兼容：无 AuditTarget 的写工具入口。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      String idempotencyKey, UUID conversationId,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, conversationId, null, executor);
    }

    private Object doRun(ToolContext ctx, String toolName, Object request,
                         String idempotencyKey, UUID conversationId,
                         AuditTarget auditTarget,
                         java.util.function.Supplier<Object> executor) {

        // 1. 白名单校验（BusinessException → 无审计，白名单失败不算工具调用）
        ToolWhitelist.ToolSpec spec = toolWhitelist.get(toolName)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未知工具: " + toolName));

        // 2. Agent 类型限制（BusinessException → REJECTED）
        if (!spec.allowedAgentTypes().isEmpty() && !spec.allowedAgentTypes().contains(ctx.agentType())) {
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(), "reason", "AGENT_TYPE_NOT_ALLOWED"));
            emitAuditIsolated(ctx, toolName, spec.riskLevel(), generateCallId(ctx, toolName, idempotencyKey),
                    "REJECTED", "AGENT_TYPE_NOT_ALLOWED", auditTarget);
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "工具 " + toolName + " 不允许 Agent 类型 " + ctx.agentType() + " 调用");
        }

        // 3. 参数校验（BusinessException → REJECTED）
        Set<ConstraintViolation<Object>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .reduce((a, b) -> a + "; " + b).orElse("参数校验失败");
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(), "reason", "INVALID_TOOL_ARGUMENT"));
            emitAuditIsolated(ctx, toolName, spec.riskLevel(), generateCallId(ctx, toolName, idempotencyKey),
                    "REJECTED", "INVALID_TOOL_ARGUMENT", auditTarget);
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, message);
        }

        // 4. 缺幂等键（写工具，BusinessException → REJECTED）
        if (spec.writable() && (idempotencyKey == null || idempotencyKey.isBlank())) {
            emitAuditIsolated(ctx, toolName, spec.riskLevel(), generateCallId(ctx, toolName, idempotencyKey),
                    "REJECTED", "MISSING_IDEMPOTENCY_KEY", auditTarget);
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, "写工具必须提供 Idempotency-Key");
        }

        // 5. 保存原上下文
        org.springframework.security.core.Authentication originalAuth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        TenantContext originalTenant = TenantContext.current();

        // 6. 绑定可信 TenantContext + RLS GUCs
        TenantContext.set(new TenantContext(ctx.tenantId(), ctx.communityId(), null));
        jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                String.class, ctx.tenantId().toString());
        jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                String.class, ctx.communityId() == null ? "" : ctx.communityId().toString());

        UUID callId = spec.writable()
                ? generateCallId(ctx, toolName, idempotencyKey)
                : generateCallId(ctx, toolName, null);

        try {
            // 7. ControlGate（BusinessException → REJECTED，统一 catch 入口）
            if (spec.writable() && conversationId != null) {
                controlGate.assertWritable(ctx, conversationId);
            }

            // 8. 执行
            Object result;
            if (spec.writable()) {
                String requestHash = IdempotentCommand.generateRequestHash(
                        ctx.agentRunId(), toolName, request.toString());
                result = idempotentCommand.execute(ctx.tenantId(), idempotencyKey, requestHash, () -> {
                    Object r = executor.get();
                    toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                    return r;
                });
            } else {
                result = executor.get();
                toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
            }

            // SUCCESS（通过 eventPublisher，BEFORE_COMMIT 持久化）
            eventPublisher.publishEvent(buildEvent(ctx, toolName, spec.riskLevel(), callId,
                    "SUCCESS", null, auditTarget));
            return result;

        } catch (BusinessException ex) {
            // 业务拒绝 → REJECTED
            emitAuditIsolated(ctx, toolName, spec.riskLevel(), callId,
                    "REJECTED", truncate(ex), auditTarget);
            throw ex;
        } catch (Exception ex) {
            // 系统/executor 异常 → FAILURE
            emitAuditIsolated(ctx, toolName, spec.riskLevel(), callId,
                    "FAILURE", truncate(ex), auditTarget);
            throw ex;
        } finally {
            // 恢复原上下文
            if (originalAuth != null) {
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(originalAuth);
            } else {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
            if (originalTenant != null) {
                TenantContext.set(originalTenant);
            } else {
                TenantContext.clear();
            }
        }
    }

    /**
     * 生成稳定 callId（SHA-256 派生，不使用 UUID.nameUUIDFromBytes/MD5）。
     * 写工具：SHA-256(agentRunId + ":" + toolName + ":" + idempotencyKey) 取前16字节。
     * 只读：SHA-256(agentRunId + ":" + toolName + ":" + randomUUID) 取前16字节。
     * 原始 Idempotency-Key 不写入审计字段。
     */
    private UUID generateCallId(ToolContext ctx, String toolName, String idempotencyKey) {
        String raw = ctx.agentRunId() + ":" + toolName;
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            raw += ":" + idempotencyKey;
        } else {
            raw += ":" + UUID.randomUUID();
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] full = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            // 取前16字节构造 UUID
            long msb = 0, lsb = 0;
            for (int i = 0; i < 8; i++) msb = (msb << 8) | (full[i] & 0xFF);
            for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (full[i] & 0xFF);
            return new UUID(msb, lsb);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private OperationsEvent buildEvent(ToolContext ctx, String toolName, String riskLevel,
                                        UUID eventId, String result, String reason,
                                        AuditTarget auditTarget) {
        String objectType;
        UUID objectId;
        if (auditTarget != null && auditTarget.objectType() != null && auditTarget.objectId() != null) {
            objectType = auditTarget.objectType();
            objectId = auditTarget.objectId();
        } else {
            // 退回到 agentRunId 作为 objectId
            objectType = "agent_run";
            objectId = ctx.agentRunId();
        }
        return new OperationsEvent(
                eventId,
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                ctx.agentRunId(), ctx.agentType(),
                null,
                "TOOL_CALL", riskLevel,
                objectType, objectId,
                null, null,
                result, reason,
                ctx.correlationId(), null);
    }

    private void emitAuditIsolated(ToolContext ctx, String toolName, String riskLevel,
                                    UUID callId, String result, String reason,
                                    AuditTarget auditTarget) {
        auditEventService.appendIsolated(
                buildEvent(ctx, toolName, riskLevel, callId, result, reason, auditTarget));
    }

    private static String truncate(Exception ex) {
        String msg = ex.getMessage();
        return msg != null ? msg.substring(0, Math.min(200, msg.length())) : null;
    }
}
