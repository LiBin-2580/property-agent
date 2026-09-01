package com.propertyagent.server.agentbridge.application;

import java.util.UUID;

/**
 * 工具调用审计目标（类型安全的目标对象标识）。
 *
 * <p>由调用方（AgentToolController）根据实际请求 DTO 提取。
 * 无法解析时使用 null，ToolPipeline 退回到 agentRunId 作为 objectId。</p>
 *
 * @param objectType 目标对象类型（conversation/workOrder/approval/collectionTask 等）
 * @param objectId   目标对象 UUID
 */
public record AuditTarget(String objectType, UUID objectId) {
}
