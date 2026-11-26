package com.propertyagent.server.knowledge.dto;

import java.util.UUID;

/**
 * 逐页策展提案摘要（契约 KnowledgeCurationProposalItem，P018）。
 *
 * <p>{@code status} 为 {@code IN_REVIEW} 或 {@code CONFLICT_SKIPPED}；
 * {@code conflictReason} 仅冲突项返回，取值为内部稳定原因码。</p>
 */
public record KnowledgeCurationProposalItem(
        String action,
        UUID articleId,
        UUID revisionId,
        String title,
        String status,
        int unverifiedCitationCount,
        int warningCount,
        String conflictReason,
        String suggestedAudience
) {
}
