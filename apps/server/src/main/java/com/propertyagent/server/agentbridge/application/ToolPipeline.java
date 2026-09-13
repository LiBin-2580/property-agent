package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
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

    private static final Logger log = LoggerFactory.getLogger(ToolPipeline.class);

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
        return doRun(ctx, toolName, request, null, null, null, null, null, executor);
    }

    /** 只读工具入口（带审计目标）。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      AuditTarget auditTarget,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, null, null, auditTarget, null, null, executor);
    }

    /** 写工具入口（带幂等键、对话 ID 和审计目标）。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      String idempotencyKey, UUID conversationId,
                      AuditTarget auditTarget,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, conversationId,
                auditTarget, null, null, executor);
    }

    /** 写工具入口：门禁通过后、幂等 claim 前执行可信对象绑定校验。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      String idempotencyKey, UUID conversationId,
                      AuditTarget auditTarget, Runnable precondition,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, conversationId,
                auditTarget, null, precondition, executor);
    }

    /**
     * 无对话目标的写工具入口：Agent 暂停时审计 REJECTED，并返回调用方定义的
     * NEEDS_HUMAN 结果；门禁发生在幂等层之前，因此不会缓存暂停结果。
     */
    @Transactional
    public Object runWithAgentPauseFallback(
            ToolContext ctx, String toolName, Object request,
            String idempotencyKey, AuditTarget auditTarget,
            java.util.function.Supplier<Object> pausedFallback,
            java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, null,
                auditTarget, pausedFallback, null, executor);
    }

    /**
     * 带前置条件的写工具入口（ControlGate 之后、IdempotentCommand 之前执行）。
     *
     * <p>precondition 抛出 BusinessException 时进入统一 REJECTED 审计出口，
     * 不产生 idempotency_record。</p>
     */
    @Transactional
    public Object runWithAgentPauseFallback(
            ToolContext ctx, String toolName, Object request,
            String idempotencyKey, AuditTarget auditTarget,
            java.util.function.Supplier<Object> pausedFallback,
            Runnable precondition,
            java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, null,
                auditTarget, pausedFallback, precondition, executor);
    }

    /** 向后兼容：无 AuditTarget 的写工具入口。 */
    @Transactional
    public Object run(ToolContext ctx, String toolName, Object request,
                      String idempotencyKey, UUID conversationId,
                      java.util.function.Supplier<Object> executor) {
        return doRun(ctx, toolName, request, idempotencyKey, conversationId,
                null, null, null, executor);
    }

    private Object doRun(ToolContext ctx, String toolName, Object request,
                         String idempotencyKey, UUID conversationId,
                         AuditTarget auditTarget,
                         java.util.function.Supplier<Object> agentPausedFallback,
                         Runnable precondition,
                         java.util.function.Supplier<Object> executor) {

        // 1. 白名单校验（BusinessException → 无审计，白名单失败不算工具调用）
        ToolWhitelist.ToolSpec spec = toolWhitelist.get(toolName)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未知工具: " + toolName));

        UUID callId = generateCallId(ctx, toolName, idempotencyKey);
        AuditTarget resolvedTarget = auditTarget != null
                ? auditTarget
                : AuditTarget.agentRun(ctx.agentRunId());

        // 2. Agent 类型限制（BusinessException → REJECTED）
        if (!spec.allowedAgentTypes().isEmpty() && !spec.allowedAgentTypes().contains(ctx.agentType())) {
            BusinessException rejected = new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "工具 " + toolName + " 不允许 Agent 类型 " + ctx.agentType() + " 调用");
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(), "reason", "AGENT_TYPE_NOT_ALLOWED"));
            emitAuditPreservingOriginal(ctx, toolName, spec.riskLevel(), callId,
                    "REJECTED", "AGENT_TYPE_NOT_ALLOWED", resolvedTarget, rejected);
            throw rejected;
        }

        // 3. 参数校验（BusinessException → REJECTED）
        Set<ConstraintViolation<Object>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .reduce((a, b) -> a + "; " + b).orElse("参数校验失败");
            BusinessException rejected = new BusinessException(
                    "INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, message);
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(), "reason", "INVALID_TOOL_ARGUMENT"));
            emitAuditPreservingOriginal(ctx, toolName, spec.riskLevel(), callId,
                    "REJECTED", "INVALID_TOOL_ARGUMENT", resolvedTarget, rejected);
            throw rejected;
        }

        // 4. 缺幂等键（写工具，BusinessException → REJECTED）
        if (spec.writable() && (idempotencyKey == null || idempotencyKey.isBlank())) {
            BusinessException rejected = new BusinessException(
                    "INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, "写工具必须提供 Idempotency-Key");
            toolAuditLogger.log(ctx, toolName, "REJECTED",
                    Map.of("riskLevel", spec.riskLevel(), "reason", "MISSING_IDEMPOTENCY_KEY"));
            emitAuditPreservingOriginal(ctx, toolName, spec.riskLevel(), callId,
                    "REJECTED", "MISSING_IDEMPOTENCY_KEY", resolvedTarget, rejected);
            throw rejected;
        }

        // 5. 绑定可信 TenantContext；任何后续异常都会精确恢复原 ThreadLocal 与 Authentication。
        try (TenantContext.Scope ignored = TenantContext.bind(
                new TenantContext(ctx.tenantId(), ctx.communityId(), null))) {
            try {
                // 6. 绑定当前事务的 RLS GUCs。
                jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                        String.class, ctx.tenantId().toString());
                jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                        String.class, ctx.communityId() == null ? "" : ctx.communityId().toString());

                // 7. 所有写工具先执行门禁；无 conversationId 时仍检查 AGENT scope。
                if (spec.writable()) {
                    controlGate.assertWritable(ctx, conversationId);
                }

                // 7b. 前置条件（BusinessException → REJECTED，不进入 IdempotentCommand）。
                if (precondition != null) {
                    precondition.run();
                }

                // 8. 执行。
                Object result;
                if (spec.writable()) {
                    String requestHash = IdempotentCommand.generateRequestHash(
                            ctx.agentRunId(), toolName, request.toString());
                    String pipelineKey = "agent-tool:" + toolName + ":" + idempotencyKey;
                    result = idempotentCommand.execute(ctx.tenantId(), pipelineKey, requestHash, () -> {
                        Object r = executor.get();
                        toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                        return r;
                    });
                } else {
                    result = executor.get();
                    toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                }

                // SUCCESS 与业务事务同生共死，由 BEFORE_COMMIT listener 落库。
                eventPublisher.publishEvent(buildEvent(ctx, toolName, spec.riskLevel(), callId,
                        "SUCCESS", null, resolvedTarget));
                return result;

            } catch (BusinessException ex) {
                String auditReason = ex instanceof AgentPausedException
                        ? "AGENT_PAUSED"
                        : ex.getCode();
                toolAuditLogger.log(ctx, toolName, "REJECTED",
                        Map.of("riskLevel", spec.riskLevel(), "reason", auditReason));
                emitAuditPreservingOriginal(ctx, toolName, spec.riskLevel(), callId,
                        "REJECTED", auditReason, resolvedTarget, ex);
                if (ex instanceof AgentPausedException && agentPausedFallback != null) {
                    return agentPausedFallback.get();
                }
                throw ex;
            } catch (RuntimeException ex) {
                toolAuditLogger.log(ctx, toolName, "FAILED",
                        Map.of("riskLevel", spec.riskLevel(), "reason", "INTERNAL_ERROR"));
                emitAuditPreservingOriginal(ctx, toolName, spec.riskLevel(), callId,
                        "FAILURE", "INTERNAL_ERROR", resolvedTarget, ex);
                throw ex;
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
        return new OperationsEvent(
                eventId,
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                ctx.agentRunId(), ctx.agentType(),
                null,
                "TOOL_CALL", riskLevel,
                auditTarget.objectType(), auditTarget.objectId(),
                null, null,
                result, reason,
                ctx.correlationId(), null);
    }

    private void emitAuditPreservingOriginal(ToolContext ctx, String toolName, String riskLevel,
                                              UUID callId, String result, String reason,
                                              AuditTarget auditTarget, RuntimeException original) {
        try {
            auditEventService.appendIsolated(
                    buildEvent(ctx, toolName, riskLevel, callId, result, reason, auditTarget));
        } catch (RuntimeException auditFailure) {
            original.addSuppressed(auditFailure);
            log.error("工具审计写入失败 tenantId={} agentRunId={} tool={} result={} failureType={}",
                    ctx.tenantId(), ctx.agentRunId(), toolName, result,
                    auditFailure.getClass().getSimpleName());
        }
    }
}
