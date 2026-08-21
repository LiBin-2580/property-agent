package com.propertyagent.server.knowledge.dto;

import java.util.List;

/**
 * 知识条目分页响应（契约 KnowledgeArticlePage）。
 */
public record KnowledgeArticlePage(
        long offset,
        int limit,
        long total,
        List<KnowledgeArticleResponse> items) {
}