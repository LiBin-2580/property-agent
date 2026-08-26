package com.propertyagent.server.agentbridge;

import java.util.UUID;

/**
 * AGENT 级 scope_id 预置 UUID 常量（P006 假设 6，Domain Model ENTITY-AGT-002 同步）。
 *
 * <p>AGENT 级 AgentControl 使用固定 UUID 映射 agent_type，
 * 与 Domain Model v1.0.2 scope_id 取值约定一致。
 * OWNER=owner_account_id、CONVERSATION=conversation_id、COLLECTION=collection_task_id（M7 使用）。</p>
 */
public final class AgentScopeConstants {

    /** 客服 Agent 预置 scope_id。 */
    public static final UUID CUSTOMER_SERVICE =
            UUID.fromString("a0000000-0000-0000-0000-000000000001");

    /** 维修 Agent 预置 scope_id。 */
    public static final UUID WORK_ORDER =
            UUID.fromString("a0000000-0000-0000-0000-000000000002");

    /** 催缴 Agent 预置 scope_id。 */
    public static final UUID COLLECTION =
            UUID.fromString("a0000000-0000-0000-0000-000000000003");

    private AgentScopeConstants() {
    }

    /**
     * 根据 agentType 映射预置 UUID。
     *
     * @param agentType Agent 类型（CUSTOMER_SERVICE/WORK_ORDER/COLLECTION）
     * @return 预置 UUID，未知类型返回 null
     */
    public static UUID resolve(String agentType) {
        if (agentType == null) {
            return null;
        }
        return switch (agentType) {
            case "CUSTOMER_SERVICE" -> CUSTOMER_SERVICE;
            case "WORK_ORDER" -> WORK_ORDER;
            case "COLLECTION" -> COLLECTION;
            default -> null;
        };
    }
}
