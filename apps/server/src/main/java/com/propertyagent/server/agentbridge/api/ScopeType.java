package com.propertyagent.server.agentbridge.api;

/**
 * 控制范围类型（契约 AgentControlScope，P006-M4-3）。
 *
 * <p>AGENT=Agent 级（预置 UUID 常量），OWNER=业主级，CONVERSATION=对话级，COLLECTION=催缴级。</p>
 */
public enum ScopeType {
    AGENT,
    OWNER,
    CONVERSATION,
    COLLECTION
}
