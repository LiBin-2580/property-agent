package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 门禁管线编排（Agent Spec §4.1 九步：白名单→参数→Tenant→状态→Control→风险→幂等→执行→审计）。
 *
 * <p>任一失败安全停止，不产生部分写入。</p>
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

    public ToolPipeline(ToolWhitelist toolWhitelist,
                        Validator validator,
                        ControlGate controlGate,
                        IdempotentCommand idempotentCommand,
                        ToolAuditLogger toolAuditLogger,
                        JdbcTemplate jdbcTemplate,
                        AuditEventService auditEventService) {
        this.toolWhitelist = toolWhitelist;
        this.validator = validator;
        this.controlGate = controlGate;
        this.idempotentCommand = idempotentCommand;
        this.toolAuditLogger = toolAuditLogger;
        this.jdbcTemplate = jdbcTemplate;
        this.auditEventService = auditEventService;
    }

    /**
     * 执行工具调用。
     *
     * @param ctx       工具上下文
     * @param toolName  工具名
     * @param request   请求对象（用于参数校验）
     * @param executor  实际执行逻辑
     * @return 工具结果
     */
    public Object run(ToolContext ctx, String toolName, Object request,
                      java.util.function.Supplier<Object> executor) {
        return run(ctx, toolName, request, null, null, executor);
    }

    /**
     * 执行工具调用（带幂等键和对话 ID）。
     *
     * @param ctx            工具上下文
     * @param toolName       工具名
     * @param request        请求对象（用于参数校验）
     * @param idempotencyKey 幂等键（写工具必填，只读工具为 null）
     * @param conversationId 对话 ID（写工具需要 ControlGate 校验）
     * @param executor       实际执行逻辑
     * @return 工具结果
     */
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
            emitToolAudit(ctx, toolName, spec.riskLevel(), "REJECTED", "AGENT_TYPE_NOT_ALLOWED");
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
            emitToolAudit(ctx, toolName, spec.riskLevel(), "REJECTED", "INVALID_TOOL_ARGUMENT");
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, message);
        }

        // 3. 保存原上下文（用于 finally 恢复）
        org.springframework.security.core.Authentication originalAuth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        com.propertyagent.server.shared.TenantContext originalTenant =
                com.propertyagent.server.shared.TenantContext.current();

        try {
            // 3a. 绑定可信 TenantContext（工具端点无 SecurityContext 认证，需要显式绑定）
            com.propertyagent.server.shared.TenantContext.set(
                    new com.propertyagent.server.shared.TenantContext(ctx.tenantId(), ctx.communityId(), null));

            // 3b. 设置 RLS GUCs（工具端点可能不在 @Transactional 内，TenantSqlInterceptor 不会自动设置）
            jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)",
                    String.class, ctx.tenantId().toString());
            jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)",
                    String.class, ctx.communityId() == null ? "" : ctx.communityId().toString());

            // 4. ControlGate（写工具需要校验对话状态）
            if (spec.writable() && conversationId != null) {
                controlGate.assertWritable(ctx, conversationId);
            }

            // 5. RiskGate（L1/L3 声明，M4 全部自动执行或创建人工任务）

            // 6. 幂等（写工具需要幂等键）
            if (spec.writable()) {
                if (idempotencyKey == null || idempotencyKey.isBlank()) {
                    throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, "写工具必须提供 Idempotency-Key");
                }
                String requestHash = IdempotentCommand.generateRequestHash(ctx.agentRunId(), toolName, request.toString());
                return idempotentCommand.execute(ctx.tenantId(), idempotencyKey, requestHash, () -> {
                    Object r = executor.get();
                    toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                    emitToolAudit(ctx, toolName, spec.riskLevel(), "SUCCESS", null);
                    return r;
                });
            }

            // 7. 执行（只读工具）
            Object result = executor.get();
            toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
            emitToolAudit(ctx, toolName, spec.riskLevel(), "SUCCESS", null);
            return result;
        } finally {
            // 恢复原 Authentication
            if (originalAuth != null) {
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(originalAuth);
            } else {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
            // 恢复原 TenantContext
            if (originalTenant != null) {
                com.propertyagent.server.shared.TenantContext.set(originalTenant);
            } else {
                com.propertyagent.server.shared.TenantContext.clear();
            }
        }
    }

    /** 发射 Agent 工具调用审计事件。 */
    private void emitToolAudit(ToolContext ctx, String toolName, String riskLevel,
                                String result, String reason) {
        try {
            auditEventService.append(new OperationsEvent(
                    UUID.nameUUIDFromBytes((ctx.agentRunId() + ":" + toolName).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    ctx.tenantId(), ctx.communityId(),
                    Instant.now(),
                    AuditEventService.DOMAIN_AGENT,
                    AuditEventService.ACTOR_AGENT,
                    ctx.agentRunId(), ctx.agentType(),
                    null,
                    "TOOL_CALL", riskLevel,
                    "agent_tool", UUID.nameUUIDFromBytes(toolName.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    null, null,
                    result, reason, ctx.agentRunId().toString(), null));
        } catch (Exception ex) {
            // 审计失败不阻塞工具执行
            org.slf4j.LoggerFactory.getLogger(ToolPipeline.class)
                    .warn("工具调用审计写入失败 toolName={}: {}", toolName, ex.getMessage());
        }
    }
}
