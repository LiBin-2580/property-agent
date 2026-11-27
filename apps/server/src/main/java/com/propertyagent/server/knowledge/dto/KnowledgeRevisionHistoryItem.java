package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.UUID;

/** 修订版历史摘要条目（契约 KnowledgeRevisionHistoryItem，仅 ROLE-001）。 */
public record KnowledgeRevisionHistoryItem(
        UUID id,
        int revisionNo,
        String status,
        String sourceKind,
        UUID parentVersionId,
        UUID curationJobId,
        UUID sourceGapId,
        String title,
        String summary,
        UUID reviewedBy,
        Instant reviewedAt,
        UUID publishedBy,
        Instant publishedAt,
        String rejectReason,
        UUID createdBy,
        Instant createdAt) {
}
