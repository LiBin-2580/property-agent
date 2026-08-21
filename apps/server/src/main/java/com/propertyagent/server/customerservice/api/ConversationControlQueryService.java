package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 对话接管状态公开查询服务（Spring Modulith 命名空间暴露，P004-M3-3）。
 *
 * <p>AC-008 框架：接管（HUMAN_TAKEOVER）或暂停期间 Agent 不得执行该对话
 * 范围内写操作。M4 agentbridge 门禁接入时复用本检查；M3 以集成测试证明语义
 * （TEST-SM-003）。tenantId 由调用方显式传入（M4 agentbridge 经可信上下文
 * 携带，不隐式依赖 TenantContext，与 identity.api/property.api 既有接口签名
 * 风格一致）。</p>
 */
public interface ConversationControlQueryService {

    /**
     * 判断 Agent 是否允许对该对话执行写操作。
     *
     * @param tenantId       租户 ID（调用方显式传入，不得为 null）
     * @param conversationId 对话 ID
     * @return control_state=HUMAN_TAKEOVER 返回 false；AGENT_ACTIVE 返回 true；
     * 对话不存在返回 false（保守拒绝，安全侧）
     */
    boolean isAgentWriteAllowed(UUID tenantId, UUID conversationId);
}
