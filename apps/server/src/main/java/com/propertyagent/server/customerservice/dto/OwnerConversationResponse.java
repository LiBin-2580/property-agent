package com.propertyagent.server.customerservice.dto;

import java.util.List;
import java.util.UUID;

/**
 * 业主视角对话详情响应（契约 OwnerConversationResponse）。
 *
 * <p>processingState 读取持久化会话状态；23.b 新建会话在业主详情中返回 WAITING_HUMAN；
 * messages 按时间升序完整返回（页面量级内，NFR-PERF-003）。</p>
 */
public record OwnerConversationResponse(
        UUID id,
        String status,
        String controlState,
        String processingState,
        List<MessageResponse> messages,
        String source) {
}
