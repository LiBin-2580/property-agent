package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.shared.BusinessException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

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

    public ToolPipeline(ToolWhitelist toolWhitelist,
                        Validator validator,
                        ControlGate controlGate,
                        IdempotentCommand idempotentCommand,
                        ToolAuditLogger toolAuditLogger) {
        this.toolWhitelist = toolWhitelist;
        this.validator = validator;
        this.controlGate = controlGate;
        this.idempotentCommand = idempotentCommand;
        this.toolAuditLogger = toolAuditLogger;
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
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST, message);
        }

        // 3. Tenant 校验（工具内执行，由应用服务负责）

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
            Object result = idempotentCommand.execute(ctx.tenantId(), idempotencyKey, requestHash, () -> {
                Object r = executor.get();
                toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
                return r;
            });
            return result;
        }

        // 7. 执行（只读工具）
        Object result = executor.get();
        toolAuditLogger.log(ctx, toolName, "EXECUTED", Map.of("riskLevel", spec.riskLevel()));
        return result;
    }
}
