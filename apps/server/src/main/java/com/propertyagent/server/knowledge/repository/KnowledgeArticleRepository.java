package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 知识页仓库接口（knowledge 模块内部使用）。
 *
 * <p>所有查询显式携带租户/小区条件（编码约定 §2.6，RLS 之外的双保险）；
 * 管理列表与制度对照显式接收可见性谓词参数（P018 §5.1）；
 * 检索路径强制传入 {@link WikiScope}（P018 §5.1）。</p>
 */
public interface KnowledgeArticleRepository {

    Optional<KnowledgeArticle> findArticleInScope(UUID tenantId, UUID communityId, UUID articleId);

    /** I5/I6 发布/停用事务的知识页行锁；缺失返回空。 */
    Optional<KnowledgeArticle> lockArticleInScope(UUID tenantId, UUID communityId, UUID articleId);

    List<KnowledgeArticle> findPublishedPair(UUID tenantId, UUID communityId, UUID leftId, UUID rightId);

    List<KnowledgeArticle> listComparisonOptions(UUID tenantId, UUID communityId, String keyword,
                                                 String visibilityAudiencesCsv, String visibilityRolesCsv,
                                                 long offset, int limit);

    long countComparisonOptions(UUID tenantId, UUID communityId, String keyword,
                                String visibilityAudiencesCsv, String visibilityRolesCsv);

    /**
     * 管理列表分页（契约 listKnowledgeArticles）。
     *
     * @param status        显式状态值；null 表示默认 DRAFT/PUBLISHED
     * @param keyword       原始 keyword（实现内做字面转义）；null/空白表示不按关键词过滤
     * @param category      显式分类精确匹配（空串匹配空串）；null 表示不按分类过滤
     * @param audience      可选受众筛选（OWNER/STAFF/REPAIR/COLLECTION）
     * @param pageType      可选知识页类型筛选
     * @param visibilityAudiencesCsv ROLE-001 传 null 表示不受限；否则为允许受众 CSV
     * @param visibilityRolesCsv     调用方库内活角色 CSV（空集用 {@code "-"}）
     */
    List<KnowledgeArticle> listArticles(UUID tenantId, UUID communityId, String status,
                                        String keyword, String category, String audience,
                                        String pageType, String revisionStatus,
                                        String visibilityAudiencesCsv, String visibilityRolesCsv,
                                        long offset, int limit);

    /** 与 {@link #listArticles} 共谓词的总数。 */
    long countArticles(UUID tenantId, UUID communityId, String status,
                       String keyword, String category, String audience, String pageType,
                       String revisionStatus, String visibilityAudiencesCsv,
                       String visibilityRolesCsv);

    /** 轻量 Wiki 页面树（不含正文；按分类、标题、ID 排序，limit 含截断探测）。 */
    List<KnowledgeArticle> listTreeNodes(UUID tenantId, UUID communityId, String status,
                                         String keyword, String category, String audience,
                                         String pageType, String revisionStatus,
                                         String visibilityAudiencesCsv, String visibilityRolesCsv,
                                         int limit);

    /** 按 slug 读取知识页（策展链接目标解析）。 */
    Optional<KnowledgeArticle> findBySlug(UUID tenantId, UUID communityId, String slug);

    /** 当前可信 Tenant/Community 中是否已有该分类值。 */
    boolean categoryExists(UUID tenantId, UUID communityId, String category);

    void insertArticle(KnowledgeArticle article);

    /** 草稿页编辑：投影列随草稿同步并递增 Lock Version（I8 仅约束工作草稿）。 */
    int updateDraftProjection(UUID tenantId, UUID communityId, UUID articleId,
                              String title, String content, String category, UUID updatedBy);

    /** 仅刷新页面的 updated_at/updated_by（如受众变更），不改变内容与 Lock Version。 */
    int touchMetadata(UUID tenantId, UUID communityId, UUID articleId, UUID updatedBy);

    /** 页面类型（路由元数据）变更；不改变对外发布内容，不递增 Lock Version。 */
    int updatePageType(UUID tenantId, UUID communityId, UUID articleId,
                       String pageType, UUID updatedBy);

    /** I5 发布：status/published_version_id/投影列同一语句更新。 */
    int markPublished(UUID tenantId, UUID communityId, UUID articleId, UUID versionId,
                      String title, String content, String category, String pageType,
                      UUID publishedBy);

    /** I6 停用：同语句清空 published_version_id 并置 DISABLED。 */
    int markDisabled(UUID tenantId, UUID communityId, UUID articleId, UUID updatedBy);

    /**
     * 返回有界 PUBLISHED 搜索候选（BR-008）。候选数和正文长度都由调用方显式限制，
     * 防止自然语言回退扫描无界知识正文；结果按 {@link WikiScope} 受众裁剪。
     */
    List<KnowledgeArticle> findPublishedSearchCandidates(
            WikiScope scope, int limit, int contentLength);

    /** 按关键词搜索已发布知识页，结果按 {@link WikiScope} 受众裁剪。 */
    List<KnowledgeArticle> searchPublished(WikiScope scope, String keyword, int limit);
}
