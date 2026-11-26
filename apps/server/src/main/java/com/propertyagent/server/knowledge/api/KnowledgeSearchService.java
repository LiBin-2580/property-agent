package com.propertyagent.server.knowledge.api;

import java.util.List;
import java.util.UUID;

/**
 * 知识库只读检索服务（@NamedInterface，供 agentKnowledgeSearch 与 P017-T10 {@code kb.article.search} 调用）。
 *
 * <p>仅检索 PUBLISHED 状态的条目（BR-008），无依据返回空列表（不编造，FR-CS-005）。
 * P018 起所有检索结果按 {@link WikiScope} 的受众/角色裁剪（§5.1）。</p>
 */
public interface KnowledgeSearchService {

    /**
     * 按关键词搜索已发布知识条目。
     *
     * <p>P018 §5.1：{@code scope} 必须由服务端根据已验证的 Agent Run / 登录会话推导，
     * 绝不允许从工具请求体携带 {@code tenantId/communityId/audience/status/role}；
     * 检索的 Tenant/Community 双重隔离与受众裁剪全部以本对象为准。</p>
     *
     * @param scope   服务端推导的可信检索范围（租户、小区、可见受众与活角色）
     * @param keyword 关键词（title/content LIKE %keyword%，转义 %/_/\）
     * @param limit   返回条目上限（≤10；null/空白关键词返回空列表）
     * @return 匹配的知识库条目列表（可能为空）
     */
    List<KnowledgeSearchResult> searchPublished(WikiScope scope, String keyword, int limit);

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
