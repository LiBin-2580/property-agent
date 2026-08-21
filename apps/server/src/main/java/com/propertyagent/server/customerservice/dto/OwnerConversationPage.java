package com.propertyagent.server.customerservice.dto;

import java.util.List;

/**
 * 业主视角对话分页响应（契约 OwnerConversationPage）。
 */
public record OwnerConversationPage(
        long offset,
        int limit,
        long total,
        List<OwnerConversationResponse> items) {
}