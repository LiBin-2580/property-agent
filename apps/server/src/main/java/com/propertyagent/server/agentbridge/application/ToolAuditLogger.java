package com.propertyagent.server.agentbridge.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 工具调用结构化审计日志（Agent Spec §5.5 字段清单，NFR-SEC-002 脱敏）。
 *
 * <p>M4 以结构化日志 + agent_run 表承载（AuditEvent 表 M8 落地，Quality Spec §10 口径）。</p>
 */
@Component
public class ToolAuditLogger {

    private static final Logger AUDIT = LoggerFactory.getLogger("tool.audit");

    /**
     * 记录工具调用审计日志。
     *
     * @param ctx     工具上下文
     * @param tool    工具名
     * @param outcome 结果（EXECUTED/REJECTED/FAILED 等）
     * @param extra   额外字段（风险等级、原因等）
     */
    public void log(ToolContext ctx, String tool, String outcome, Map<String, String> extra) {
        AUDIT.info("tool_call tenant={} community={} tool={} agentRunId={} agentType={} correlationId={} outcome={} riskLevel={} reason={}",
                ctx.tenantId(),
                ctx.communityId(),
                tool,
                ctx.agentRunId(),
                ctx.agentType(),
                ctx.correlationId(),
                outcome,
                extra.getOrDefault("riskLevel", ""),
                extra.getOrDefault("reason", ""));
    }
}
