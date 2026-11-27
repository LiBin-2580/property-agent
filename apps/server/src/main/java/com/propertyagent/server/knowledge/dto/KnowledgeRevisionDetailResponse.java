package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 历史或当前修订版详情（契约 KnowledgeRevisionDetailResponse，仅 ROLE-001）。 */
public record KnowledgeRevisionDetailResponse(
        UUID id,
        UUID articleId,
        int revisionNo,
        String title,
        String summary,
        List<String> aliases,
        String category,
        String contentMd,
        List<String> headings,
        String status,
        String sourceKind,
        UUID parentVersionId,
        UUID curationJobId,
        UUID sourceGapId,
        UUID reviewedBy,
        Instant reviewedAt,
        UUID publishedBy,
        Instant publishedAt,
        String rejectReason,
        List<SectionItem> sections,
        List<KnowledgeCitationResponse> citations,
        List<String> piiWarnings,
        List<String> dynamicFactWarnings,
        Instant createdAt) {

    public record SectionItem(
            UUID id,
            int ordinal,
            String heading,
            List<String> headingPath,
            String anchor,
            String content,
            int charCount) {
    }
}
