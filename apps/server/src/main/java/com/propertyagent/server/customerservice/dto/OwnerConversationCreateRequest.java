package com.propertyagent.server.customerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 业主发起对话请求（契约 OwnerConversationCreateRequest）。
 *
 * <p>unitId 可选（业主未选房屋时以内容沟通）；content 为首条消息，必填。
 * channel 恒 OWNER_WEB（业主网页端发起，假设 9：前端不展示渠道）。</p>
 */
public record OwnerConversationCreateRequest(
        UUID unitId,
        @NotBlank @Size(min = 1, max = 4000) String content,
        List<UUID> attachmentIds) {
}