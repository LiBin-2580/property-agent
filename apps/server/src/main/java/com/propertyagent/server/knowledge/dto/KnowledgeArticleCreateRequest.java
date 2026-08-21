package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建知识条目请求（契约 KnowledgeArticleCreateRequest，FR-CS-001）。
 */
public record KnowledgeArticleCreateRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank String content,
        @Size(max = 64) String category) {
}