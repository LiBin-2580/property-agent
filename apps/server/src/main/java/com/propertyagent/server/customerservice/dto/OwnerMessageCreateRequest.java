package com.propertyagent.server.customerservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 业主发送消息请求（契约 OwnerMessageCreateRequest）。
 *
 * <p>channel 恒 OWNER_WEB（业主网页端发送，假设 9）。</p>
 */
public record OwnerMessageCreateRequest(
        @NotBlank @Size(min = 1, max = 4000) String content,
        List<UUID> attachmentIds) {
}