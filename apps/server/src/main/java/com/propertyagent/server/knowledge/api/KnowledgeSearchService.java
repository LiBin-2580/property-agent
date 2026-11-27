package com.propertyagent.server.knowledge.api;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 知识库只读检索服务（@NamedInterface，供 P017-T10 / P018 Phase 3 {@code kb.article.search} 与沙盒调用）。
 *
 * <p>仅检索 PUBLISHED 状态的条目（BR-008），无依据返回空列表（不编造，FR-CS-005）。
 * P018 起所有检索结果按 {@link WikiScope} 的受众/角色裁剪（§5.1）；Phase 3 升级为检索当前
 * {@code PUBLISHED} 修订版与章节并遵守 {@code internal_wiki_outbound_enabled} 门禁。</p>
 */
public interface KnowledgeSearchService {

    /**
     * 按关键词搜索已发布知识条目（兼容门面）。
     */
    List<KnowledgeSearchResult> searchPublished(WikiScope scope, String keyword, int limit);

    /**
     * 员工助手 {@code kb.article.search} 专用检索（P018 Phase 3 Q2/Q3/Q7）：
     * 根据小区 {@code internal_wiki_outbound_enabled} 自动决定是否收缩为仅 {@code OWNER} 公开页，
     * 并返回修订版与章节级结构化命中结果。
     */
    StaffWikiSearchOutcome searchPublishedForStaff(
            UUID tenantId,
            UUID communityId,
            Set<String> activeRoles,
            String keyword,
            String pageType,
            int limit);

    /**
     * 按显式 {@link WikiScope} 执行修订版与章节级只读检索（供沙盒 {@code STAFF} 视角复用）。
     */
    List<WikiSearchHit> searchPublishedWiki(
            WikiScope scope,
            String keyword,
            String pageType,
            int limit);

    /**
     * 兼容知识库搜索结果。
     */
    record KnowledgeSearchResult(
            UUID articleId,
            String title,
            String snippet,
            String category
    ) {
    }

    /**
     * 员工助手 Wiki 章节级检索单条结果（P018 Phase 3 Q7，白名单字段投影）。
     */
    record WikiSearchHit(
            UUID articleId,
            String title,
            String snippet,
            String category,
            String pageType,
            int revisionNo,
            List<String> audiences,
            String sectionHeading,
            String sectionAnchor
    ) {
    }

    /**
     * 员工助手检索返回包（含内部知识外发关闭降级标记）。
     */
    record StaffWikiSearchOutcome(
            List<WikiSearchHit> items,
            boolean internalWikiExcluded
    ) {
    }
}
