package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 对话自动化门禁端口（Spring Modulith，customerservice.api 定义）。
 *
 * <p>customerservice.application.MessageSendService 通过本接口检查对话是否处于
 * PAUSED 状态，以决定是否触发 AgentRun 登记。实现由 agentbridge 模块提供
 * （AgentControlConversationAutomationGate），依赖方向单向：
 * agentbridge → customerservice.api，无环。</p>
 *
 * <p>方法显式接收 tenantId/communityId/conversationId，不依赖隐式跨请求状态，
 * 与 customerservice.api 既有端口（ConversationControlQueryService）签名风格一致。</p>
 */
public interface ConversationAutomationGate {

    /**
     * 检查指定对话是否处于 PAUSED 状态（CONVERSATION 级控制项）。
     *
     * @param tenantId       租户 ID（调用方显式传入，不得为 null）
     * @param communityId    小区 ID
     * @param conversationId 对话 ID
     * @return 存在 CONVERSATION 级 PAUSED 控制项返回 true
     */
    boolean isConversationPaused(UUID tenantId, UUID communityId, UUID conversationId);
}
