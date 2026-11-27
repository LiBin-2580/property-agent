package com.propertyagent.server.knowledge.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 知识页仓库实现（MyBatis-Plus + 显式注解 SQL，ADR-011）。
 *
 * <p>Wrapper 不传出 Repository 边界（编码约定 §2.6）；分页手写 LIMIT/OFFSET；
 * 查询一律 selectList（P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor，
 * 空上下文 GUC 空串强转 uuid 崩溃）。</p>
 *
 * <p>P018：列表/制度对照/Agent 检索的受众可见性谓词由 Mapper 参数承担，
 * 本类只负责把 {@link WikiScope} 归一为 CSV 谓词参数。</p>
 */
@Repository
public class KnowledgeArticleRepositoryImpl implements KnowledgeArticleRepository {

    private final KnowledgeArticleMapper articleMapper;

    public KnowledgeArticleRepositoryImpl(KnowledgeArticleMapper articleMapper) {
        this.articleMapper = articleMapper;
    }

    @Override
    public Optional<KnowledgeArticle> findArticleInScope(UUID tenantId, UUID communityId, UUID articleId) {
        return Optional.ofNullable(articleMapper.findInScope(tenantId, communityId, articleId));
    }

    @Override
    public Optional<KnowledgeArticle> lockArticleInScope(UUID tenantId, UUID communityId, UUID articleId) {
        return Optional.ofNullable(articleMapper.lockInScope(tenantId, communityId, articleId));
    }

    @Override
    public List<KnowledgeArticle> findPublishedPair(UUID tenantId, UUID communityId, UUID leftId, UUID rightId) {
        return articleMapper.selectList(new LambdaQueryWrapper<KnowledgeArticle>()
                .eq(KnowledgeArticle::getTenantId, tenantId)
                .eq(KnowledgeArticle::getCommunityId, communityId)
                .eq(KnowledgeArticle::getStatus, "PUBLISHED")
                .in(KnowledgeArticle::getId, List.of(leftId, rightId)));
    }

    @Override
    public List<KnowledgeArticle> listComparisonOptions(UUID tenantId, UUID communityId, String keyword,
                                                        String visibilityAudiencesCsv, String visibilityRolesCsv,
                                                        long offset, int limit) {
        return articleMapper.comparisonOptions(tenantId, communityId, toLikePattern(keyword),
                visibilityAudiencesCsv, visibilityRolesCsv, offset, limit);
    }

    @Override
    public long countComparisonOptions(UUID tenantId, UUID communityId, String keyword,
                                       String visibilityAudiencesCsv, String visibilityRolesCsv) {
        return articleMapper.countComparisonOptions(tenantId, communityId, toLikePattern(keyword),
                visibilityAudiencesCsv, visibilityRolesCsv);
    }

    @Override
    public List<KnowledgeArticle> listArticles(UUID tenantId, UUID communityId, String status,
                                               String keyword, String category, String audience,
                                               String pageType, String revisionStatus,
                                               String visibilityAudiencesCsv,
                                               String visibilityRolesCsv, long offset, int limit) {
        return articleMapper.selectManagedPage(tenantId, communityId, status,
                toLikePattern(keyword), category, audience, pageType, revisionStatus,
                visibilityAudiencesCsv, visibilityRolesCsv, offset, limit);
    }

    @Override
    public long countArticles(UUID tenantId, UUID communityId, String status,
                              String keyword, String category, String audience, String pageType,
                              String revisionStatus, String visibilityAudiencesCsv,
                              String visibilityRolesCsv) {
        return articleMapper.countManaged(tenantId, communityId, status,
                toLikePattern(keyword), category, audience, pageType, revisionStatus,
                visibilityAudiencesCsv, visibilityRolesCsv);
    }

    @Override
    public List<KnowledgeArticle> listTreeNodes(UUID tenantId, UUID communityId, String status,
                                                String keyword, String category, String audience,
                                                String pageType, String revisionStatus,
                                                String visibilityAudiencesCsv,
                                                String visibilityRolesCsv, int limit) {
        return articleMapper.selectTreeNodes(tenantId, communityId, status,
                toLikePattern(keyword), category, audience, pageType, revisionStatus,
                visibilityAudiencesCsv, visibilityRolesCsv, limit);
    }

    @Override
    public boolean categoryExists(UUID tenantId, UUID communityId, String category) {
        return articleMapper.categoryExists(tenantId, communityId, category);
    }

    @Override
    public Optional<KnowledgeArticle> findBySlug(UUID tenantId, UUID communityId, String slug) {
        return Optional.ofNullable(articleMapper.findBySlug(tenantId, communityId, slug));
    }

    /**
     * keyword → 字面子串 LIKE pattern（M0 取证 evidence §2.2 冻结算法）。
     *
     * <p>必须先转义反斜杠本身，再转义 {@code %} 与 {@code _}，配合 SQL 端
     * {@code ESCAPE '\'}；顺序不可换，否则二次转义。keyword 为空白返回 null
     * （不加过滤条件）。</p>
     */
    private static String toLikePattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String escaped = keyword.trim()
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    @Override
    public void insertArticle(KnowledgeArticle article) {
        articleMapper.insert(article);
    }

    @Override
    public int updateDraftProjection(UUID tenantId, UUID communityId, UUID articleId,
                                     String title, String content, String category, UUID updatedBy) {
        return articleMapper.updateDraftProjection(tenantId, communityId, articleId,
                title, content, category, updatedBy);
    }

    @Override
    public int touchMetadata(UUID tenantId, UUID communityId, UUID articleId, UUID updatedBy) {
        return articleMapper.touchMetadata(tenantId, communityId, articleId, updatedBy);
    }

    @Override
    public int updatePageType(UUID tenantId, UUID communityId, UUID articleId,
                              String pageType, UUID updatedBy) {
        return articleMapper.updatePageType(tenantId, communityId, articleId, pageType, updatedBy);
    }

    @Override
    public int markPublished(UUID tenantId, UUID communityId, UUID articleId, UUID versionId,
                             String title, String content, String category, String pageType,
                             UUID publishedBy) {
        return articleMapper.markPublished(tenantId, communityId, articleId, versionId,
                title, content, category, pageType, publishedBy);
    }

    @Override
    public int markDisabled(UUID tenantId, UUID communityId, UUID articleId, UUID updatedBy) {
        return articleMapper.markDisabled(tenantId, communityId, articleId, updatedBy);
    }

    @Override
    public List<KnowledgeArticle> findPublishedSearchCandidates(
            WikiScope scope, int limit, int contentLength) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        int safeContentLength = Math.max(1, Math.min(contentLength, 4000));
        return articleMapper.searchCandidatesScoped(scope.tenantId(), scope.communityId(),
                safeContentLength, audiencesCsv(scope), rolesCsv(scope),
                safeLimit);
    }

    @Override
    public List<KnowledgeArticle> searchPublished(WikiScope scope, String keyword, int limit) {
        // 转义 LIKE 通配符与反斜杠本身（顺序不可换，否则二次转义）。
        String escaped = keyword
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        String pattern = "%" + escaped + "%";
        return articleMapper.searchPublishedScoped(scope.tenantId(), scope.communityId(), pattern,
                audiencesCsv(scope), rolesCsv(scope), Math.min(limit, 10));
    }

    private static String audiencesCsv(WikiScope scope) {
        return KnowledgeJdbcScope.csvOrNone(scope.allowedAudiences());
    }

    private static String rolesCsv(WikiScope scope) {
        return KnowledgeJdbcScope.csvOrNone(scope.activeStaffRoles());
    }
}
