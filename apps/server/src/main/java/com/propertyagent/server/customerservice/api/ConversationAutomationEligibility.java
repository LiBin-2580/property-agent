package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 对话 Agent 自动化资格端口（@NamedInterface，27.d-S1）。
 *
 * <p>agentbridge 在登记 Agent Run 前二次校验：系统催缴通知会话
 * （source=COLLECTION_REMINDER）不参与 Agent 自动化，即使上游错误发布了
 * MessageSentEvent 也不得登记。实现位于 customerservice.application。</p>
 */
public interface ConversationAutomationEligibility {

    /**
     * @return true 表示该会话允许 Agent 自动化；会话不存在或为系统通知会话返回 false
     */
    boolean isAgentAutomationAllowed(UUID tenantId, UUID conversationId);
}
