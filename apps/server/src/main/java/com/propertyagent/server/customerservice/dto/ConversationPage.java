package com.propertyagent.server.customerservice.dto;

import java.util.List;

/**
 * 对话分页响应（契约 ConversationPage，客服视角）。
 */
public record ConversationPage(
        long offset,
        int limit,
        long total,
        List<ConversationSummaryResponse> items) {
}