package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 知识缺口分页列表（契约 KnowledgeGapPage，P018 Phase 2，仅 ROLE-001）。 */
public record KnowledgeGapPage(
        long offset,
        int limit,
        long total,
        List<GapItem> items) {

    public record GapItem(
            UUID id,
            String audience,
            String sampleQuestionRedacted,
            String agentType,
            int occurrenceCount,
            Instant lastSeenAt,
            String status,
            UUID resolvedArticleId,
            String resolvedArticleTitle,
            Instant archivedAt,
            List<UUID> pendingProposalArticleIds,
            Instant createdAt) {
    }
}
