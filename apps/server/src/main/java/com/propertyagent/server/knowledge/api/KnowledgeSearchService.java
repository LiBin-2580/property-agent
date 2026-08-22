package com.propertyagent.server.knowledge.api;

import java.util.List;
import java.util.UUID;

/**
 * 知识库只读检索服务（@NamedInterface，供 agentKnowledgeSearch 工具调用）。
 *
 * <p>仅检索 PUBLISHED 状态的条目（BR-008），无依据返回空列表（不编造，FR-CS-005）。</p>
 */
public interface KnowledgeSearchService {

    /**
     * 按关键词搜索已发布知识库条目。
     *
     * @param tenantId  租户 ID
     * @param keyword   关键词（title/content LIKE %keyword%，转义 %/_）
     * @param limit     返回条目上限（≤10）
     * @return 匹配的知识库条目列表（可能为空）
     */
    List<KnowledgeSearchResult> searchPublished(UUID tenantId, String keyword, int limit);

    /**
     * 知识库搜索结果。
     */
    record KnowledgeSearchResult(
            UUID articleId,
            String title,
            String snippet,
            String category
    ) {
    }
}
