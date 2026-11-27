package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 知识页双向链接响应（契约 KnowledgeLinksResponse，P018 Phase 2）。 */
public record KnowledgeLinksResponse(
        List<LinkItem> outgoing,
        List<LinkItem> incoming) {

    public record LinkItem(
            UUID id,
            String relation,
            String status,
            String label,
            UUID curationJobId,
            Instant createdAt,
            PeerArticle peer) {
    }

    public record PeerArticle(
            UUID id,
            String slug,
            String title,
            String category,
            String pageType,
            String status) {
    }
}
