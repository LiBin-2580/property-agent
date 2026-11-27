package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 内容修订版响应（契约 KnowledgeRevisionResponse）。 */
public record KnowledgeRevisionResponse(
        UUID id,
        UUID articleId,
        int revisionNo,
        String title,
        String summary,
        List<String> aliases,
        String category,
        String contentMd,
        String status,
        String sourceKind,
        List<KnowledgeCitationResponse> citations,
        List<String> piiWarnings,
        List<String> dynamicFactWarnings,
        Instant createdAt) {
}
