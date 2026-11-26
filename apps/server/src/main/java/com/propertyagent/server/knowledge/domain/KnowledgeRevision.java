package com.propertyagent.server.knowledge.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 内容修订版（P018 §1，表 {@code knowledge_article_version}）。
 *
 * <p>不可变内容快照；与 {@code knowledge_article.version}（乐观锁版本）严格区分。
 * 状态机：{@code DRAFT → IN_REVIEW → PUBLISHED → SUPERSEDED}，退回 {@code REJECTED}。</p>
 */
public record KnowledgeRevision(
        UUID id,
        UUID tenantId,
        UUID communityId,
        UUID articleId,
        int versionNo,
        String title,
        String summary,
        List<String> aliases,
        String category,
        String contentMd,
        List<String> headings,
        String contentHash,
        String status,
        String sourceKind,
        UUID parentVersionId,
        UUID curationJobId,
        UUID reviewedBy,
        Instant reviewedAt,
        UUID publishedBy,
        Instant publishedAt,
        String rejectReason,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt) {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_IN_REVIEW = "IN_REVIEW";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    public static final String STATUS_SUPERSEDED = "SUPERSEDED";
    public static final String STATUS_REJECTED = "REJECTED";

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_IMPORT = "IMPORT";
    public static final String SOURCE_LLM_DRAFT = "LLM_DRAFT";
    public static final String SOURCE_ROLLBACK = "ROLLBACK";

    public boolean activeWorking() {
        return STATUS_DRAFT.equals(status) || STATUS_IN_REVIEW.equals(status);
    }

    public boolean llmDraft() {
        return SOURCE_LLM_DRAFT.equals(sourceKind);
    }
}
