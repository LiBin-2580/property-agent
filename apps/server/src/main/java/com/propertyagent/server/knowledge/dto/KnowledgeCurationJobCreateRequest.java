package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 提交 LLM Wiki 编译策展作业（契约 KnowledgeCurationJobCreateRequest，P018）。
 *
 * <p>Phase 1 支持 {@code COMPILE_IMPORT}、{@code COMPILE_TEXT} 与
 * {@code ENRICH_LEGACY}；其余枚举值在应用服务内拒绝。</p>
 */
public record KnowledgeCurationJobCreateRequest(
        @NotBlank String jobType,
        UUID sourceDocumentId,
        @Size(max = 60_000) String rawText,
        List<UUID> articleIds
) {
}
