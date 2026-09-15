package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 对话处理状态更新接口（agentbridge 依赖 customerservice.api，方向单向无环）。
 *
 * <p>Dispatcher 回写 conversation.processing_state 时调用；
 * 条件更新，不经乐观锁（假设 9：processing_state 是展示状态，非业务状态机字段）。</p>
 */
public interface ConversationProcessingStateUpdater {

    /**
     * 更新对话处理状态。
     *
     * @param tenantId       租户 ID
     * @param conversationId 对话 ID
     * @param processingState 新状态（PROCESSING/RESULT/WAITING_HUMAN/DEGRADED/FAILED）
     */
    void updateProcessingState(UUID tenantId, UUID conversationId, String processingState);

    /**
     * Agent 已创建人工处理任务后，把仍处于 OPEN 的源对话标记为等待客服。
     * 已为 WAITING_STAFF 时按幂等成功处理，其他业务状态拒绝覆盖。
     */
    void markWaitingStaff(UUID tenantId, UUID conversationId);
}
