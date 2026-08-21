package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 知识条目响应（契约 KnowledgeArticleResponse）。
 */
public record KnowledgeArticleResponse(
        UUID id,
        String title,
        String content,
        String category,
        String status,
        Long version,
        Instant publishedAt,
        UUID publishedBy,
        Instant createdAt) {
}