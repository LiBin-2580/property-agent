package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 知识库仓库接口（knowledge 模块内部使用）。
 *
 * <p>所有查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * 查询一律 selectList（P003 §12 发现 1，spec Always do）。</p>
 */
public interface KnowledgeArticleRepository {

    Optional<KnowledgeArticle> findArticleById(UUID tenantId, UUID articleId);

    List<KnowledgeArticle> listArticles(UUID tenantId, String status, long offset, int limit);

    long countArticles(UUID tenantId, String status);

    void insertArticle(KnowledgeArticle article);

    /** 乐观锁更新（@Version，返回受影响行数，0 表示版本冲突）。 */
    int updateArticle(KnowledgeArticle article);

    /**
     * 返回有界 PUBLISHED 搜索候选（BR-008）。候选数和正文长度都由调用方显式限制，
     * 防止自然语言回退扫描无界知识正文。
     */
    List<KnowledgeArticle> findPublishedSearchCandidates(
            UUID tenantId, int limit, int contentLength);

    /**
     * 按关键词搜索已发布知识库条目（P006-M4-2 agentKnowledgeSearch 工具）。
     *
     * @param tenantId 租户 ID
     * @param keyword  关键词（title/content LIKE %keyword%，转义 %/_）
     * @param limit    返回条目上限（≤10）
     * @return 匹配的知识库条目列表（可能为空）
     */
    List<KnowledgeArticle> searchPublished(UUID tenantId, String keyword, int limit);
}
