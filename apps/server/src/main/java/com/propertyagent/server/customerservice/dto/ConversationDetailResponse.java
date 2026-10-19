package com.propertyagent.server.customerservice.dto;

import java.util.List;
import java.util.UUID;

/**
 * 对话详情响应（契约 ConversationDetailResponse，客服视角）。
 */
public record ConversationDetailResponse(
        UUID id,
        String status,
        String controlState,
        String ownerName,
        String unitName,
        List<MessageResponse> messages,
        RelatedObjects relatedObjects,
        List<ConversationWorkOrderSourceSummary> workOrderSources,
        String processingState,
        boolean agentPaused,
        String source) {
}
