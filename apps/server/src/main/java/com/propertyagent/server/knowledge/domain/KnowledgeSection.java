package com.propertyagent.server.knowledge.domain;

import java.util.List;
import java.util.UUID;

/** 章节（P018 §1，表 {@code knowledge_section}）：最小检索、引用与核验单元。 */
public record KnowledgeSection(
        UUID id,
        UUID versionId,
        int ordinal,
        String heading,
        List<String> headingPath,
        String anchor,
        String content,
        int charCount,
        String contentHash) {
}
