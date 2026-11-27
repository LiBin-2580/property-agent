package com.propertyagent.server.customerservice.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 消息响应（契约 MessageResponse）。
 *
 * <p>attachment_ids / related_object_ids M3 恒空数组（字段保留，M4+ 接线）。
 * kind / followUpQuestions / sources 为 Agent 回复元数据（V13_1），人工/业主消息为 null。</p>
 *
 * <p>P018：{@code sources} 升级为强类型引用，携带 {@code versionId/sectionId/anchor/
 * headingPath} 供管理端追溯；业主端投影必须经
 * {@link ConversationResponseAssembler#ownerMessage} 裁剪内部 {@code versionId/sectionId}。</p>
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
        Instant createdAt,
        String kind,
        List<String> followUpQuestions,
        List<AgentReplySource> sources) {

    /**
     * Agent 来源引用（契约 AgentReplySource）。
     */
    public record AgentReplySource(
            String reference,
            String title,
            String snippet,
            UUID versionId,
            UUID sectionId,
            String anchor,
            List<String> headingPath) {
    }
}
