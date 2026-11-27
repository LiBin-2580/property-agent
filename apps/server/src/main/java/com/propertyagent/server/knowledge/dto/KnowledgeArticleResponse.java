package com.propertyagent.server.knowledge.dto;

import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 知识页响应（P018 扩展；契约 KnowledgeArticleResponse）。
 *
 * <p>{@code title/content/category} 仍取旧投影列（已发布页是当前 PUBLISHED 修订版内容），
 * {@code summary/aliases} 取页面当前可见修订版（已发布页取 PUBLISHED，草稿页取工作修订版）。</p>
 */
public record KnowledgeArticleResponse(
        UUID id,
        String slug,
        String pageType,
        String title,
        String summary,
        List<String> aliases,
        String content,
        String category,
        String status,
        Long version,
        UUID publishedVersionId,
        UUID workingVersionId,
        String workingVersionStatus,
        List<KnowledgeAudienceRule> audiences,
        Instant publishedAt,
        UUID publishedBy,
        Instant createdAt) {
}
