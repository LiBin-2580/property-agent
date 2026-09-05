package com.propertyagent.server.agentbridge.application;

import java.util.UUID;

/**
 * 工具调用审计目标（类型安全的目标对象标识）。
 *
 * <p>由调用方（AgentToolController）根据实际请求 DTO 提取。
 * 没有独立业务目标时必须显式使用 {@link #agentRun(UUID)}。</p>
 *
 * @param objectType 目标对象类型（conversation/workOrder/approval/collectionTask 等）
 * @param objectId   目标对象 UUID
 */
public record AuditTarget(String objectType, UUID objectId) {

    public AuditTarget {
        if (objectType == null || objectType.isBlank()) {
            throw new IllegalArgumentException("审计目标 objectType 不能为空");
        }
        if (objectId == null) {
            throw new IllegalArgumentException("审计目标 objectId 不能为空");
        }
    }

    public static AuditTarget agentRun(UUID agentRunId) {
        return new AuditTarget("agent_run", agentRunId);
    }
}
