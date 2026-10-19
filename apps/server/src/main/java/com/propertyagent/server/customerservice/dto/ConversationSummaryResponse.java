package com.propertyagent.server.customerservice.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 对话摘要响应（契约 ConversationSummaryResponse，客服视角列表项）。
 */
public record ConversationSummaryResponse(
        UUID id,
        String ownerName,
        String unitName,
        String status,
        String controlState,
        Instant lastMessageAt,
        String lastMessagePreview,
        boolean agentPaused,
        String source) {
}