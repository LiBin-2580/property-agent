package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 提交 LLM Wiki 编译策展作业（契约 KnowledgeCurationJobCreateRequest，P018）。
 *
 * <p>Phase 1 支持 {@code COMPILE_IMPORT}、{@code COMPILE_TEXT}、{@code ENRICH_LEGACY}；
 * Phase 2 新增 {@code GAP_TO_FAQ}（须传 {@code gapIds} 与 {@code managerGuidance}，
 * 可选 {@code targetArticleId}）。</p>
 */
public record KnowledgeCurationJobCreateRequest(
        @NotBlank String jobType,
        UUID sourceDocumentId,
        @Size(max = 60_000) String rawText,
        List<UUID> articleIds,
        List<UUID> gapIds,
        @Size(max = 5_000) String managerGuidance,
        UUID targetArticleId
) {
    public KnowledgeCurationJobCreateRequest(String jobType, UUID sourceDocumentId,
                                             String rawText, List<UUID> articleIds) {
        this(jobType, sourceDocumentId, rawText, articleIds, null, null, null);
    }
}
