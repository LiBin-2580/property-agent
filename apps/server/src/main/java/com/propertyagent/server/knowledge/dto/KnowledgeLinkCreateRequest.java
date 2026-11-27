package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** 手动新增知识页链接请求（契约 KnowledgeLinkCreateRequest，P018 Phase 2）。 */
public record KnowledgeLinkCreateRequest(
        @NotNull UUID toArticleId,
        @NotNull
        @Pattern(regexp = "RELATED|PREREQUISITE|SUPERSEDES|SEE_ALSO", message = "链接关系类型无效")
        String relation,
        @Size(max = 200) String label) {
}
