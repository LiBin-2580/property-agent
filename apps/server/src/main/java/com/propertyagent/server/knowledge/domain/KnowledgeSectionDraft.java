package com.propertyagent.server.knowledge.domain;

import java.util.List;

/**
 * 一个待落库的章节草稿（尚未分配数据库主键）。
 *
 * <p>由 {@code SectionSplitterService} 确定性生成，仓库层只负责持久化，
 * 因此本值对象留在 domain 包，避免仓库反向依赖应用层。</p>
 */
public record KnowledgeSectionDraft(
        int ordinal,
        String heading,
        List<String> headingPath,
        String anchor,
        String content,
        int charCount,
        String contentHash) {
}
