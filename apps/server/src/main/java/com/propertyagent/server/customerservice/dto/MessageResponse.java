package com.propertyagent.server.customerservice.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 消息响应（契约 MessageResponse）。
 *
 * <p>attachment_ids / related_object_ids M3 恒空数组（字段保留，M4+ 接线）。</p>
 */
public record MessageResponse(
        UUID id,
        UUID conversationId,
        String senderType,
        String senderName,
        String channel,
        String content,
        List<UUID> attachmentIds,
        List<String> relatedObjectIds,
        Instant createdAt) {
}