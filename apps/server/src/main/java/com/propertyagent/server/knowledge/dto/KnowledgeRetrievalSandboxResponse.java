package com.propertyagent.server.knowledge.dto;

import java.util.List;
import java.util.UUID;

/** 检索调试沙盒诊断响应（契约 KnowledgeRetrievalSandboxResponse，P018 Phase 2/3）。 */
public record KnowledgeRetrievalSandboxResponse(
        String audience,
        String simulateRole,
        String outcome,
        String catalogMode,
        int totalPublishedPages,
        List<String> selectedCategories,
        List<CandidatePage> candidatePages,
        String navigationReason,
        List<LinkedHintItem> linkedHints,
        List<SectionPreviewItem> matchedSections,
        boolean truncated,
        String evidenceSufficiency,
        String answerPreview,
        List<SourceItem> sources,
        Boolean evidenceGatePassed,
        String failureCode,
        String failureMessage,
        Timings timingsMs) {

    public record CandidatePage(
            UUID pageId,
            String title,
            String category,
            String pageType,
            String summary) {
    }

    public record LinkedHintItem(
            String relation,
            UUID sourcePageId,
            UUID targetPageId,
            String targetTitle,
            String summary) {
    }

    public record SectionPreviewItem(
            UUID pageId,
            String title,
            String category,
            String pageType,
            Integer revisionNo,
            UUID sectionId,
            String anchor,
            String heading,
            String snippet) {
    }

    public record SourceItem(
            String reference,
            String title,
            String snippet,
            UUID versionId,
            UUID sectionId,
            String anchor,
            List<String> headingPath) {
    }

    public record Timings(
            long indexMs,
            long navigateMs,
            long readPagesMs,
            long composeMs,
            long totalMs) {
    }
}
