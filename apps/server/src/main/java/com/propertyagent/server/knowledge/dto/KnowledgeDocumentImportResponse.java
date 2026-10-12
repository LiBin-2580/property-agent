package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.UUID;

/** 知识文档导入结果，不含原文件名或提取正文。 */
public record KnowledgeDocumentImportResponse(
        UUID articleId,
        String title,
        String category,
        String status,
        String sourceFormat,
        Instant createdAt
) {
}
