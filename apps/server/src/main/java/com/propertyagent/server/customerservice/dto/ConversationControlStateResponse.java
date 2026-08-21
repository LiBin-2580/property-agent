package com.propertyagent.server.customerservice.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 接管/归还响应（契约 ConversationControlStateResponse，FR-CS-008）。
 *
 * <p>required 仅 conversationId/controlState；operatedBy/operatedAt 可选，
 * 本实现恒返回非空（操作人 displayName + 操作时间），避免前端处理 null
 * （P004-M3-3 spec 假设 6）。</p>
 */
public record ConversationControlStateResponse(
        UUID conversationId,
        String controlState,
        String operatedBy,
        Instant operatedAt) {
}
