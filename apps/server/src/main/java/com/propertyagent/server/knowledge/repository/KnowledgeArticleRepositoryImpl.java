package com.propertyagent.server.knowledge.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 知识库仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>Wrapper 不传出 Repository 边界（编码约定 §2.6）；分页手写 LIMIT/OFFSET；
 * 查询一律 selectList（P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor，
 * 空上下文 GUC 空串强转 uuid 崩溃）。</p>
 */
@Repository
public class KnowledgeArticleRepositoryImpl implements KnowledgeArticleRepository {

    private final KnowledgeArticleMapper articleMapper;

    public KnowledgeArticleRepositoryImpl(KnowledgeArticleMapper articleMapper) {
        this.articleMapper = articleMapper;
    }

    @Override
    public Optional<KnowledgeArticle> findArticleById(UUID tenantId, UUID articleId) {
        return articleMapper.selectList(new LambdaQueryWrapper<KnowledgeArticle>()
                        .eq(KnowledgeArticle::getTenantId, tenantId)
                        .eq(KnowledgeArticle::getId, articleId)
                        .last("LIMIT 1"))
                .stream().findFirst();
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
                                                        long offset, int limit) {
        return articleMapper.comparisonOptions(tenantId, communityId, toLikePattern(keyword), offset, limit);
    }

    @Override
    public long countComparisonOptions(UUID tenantId, UUID communityId, String keyword) {
        return articleMapper.countComparisonOptions(tenantId, communityId, toLikePattern(keyword));
    }

    @Override
    public List<KnowledgeArticle> listArticles(UUID tenantId, UUID communityId, String status,
                                               String keyword, String category,
                                               long offset, int limit) {
        return articleMapper.selectManagedPage(tenantId, communityId, status,
                toLikePattern(keyword), category, offset, limit);
    }

    @Override
    public long countArticles(UUID tenantId, UUID communityId, String status,
                              String keyword, String category) {
        return articleMapper.countManaged(tenantId, communityId, status,
                toLikePattern(keyword), category);
    }

    @Override
    public boolean categoryExists(UUID tenantId, UUID communityId, String category) {
        return articleMapper.categoryExists(tenantId, communityId, category);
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
    public int updateArticle(KnowledgeArticle article) {
        return articleMapper.updateById(article);
    }

    @Override
    public List<KnowledgeArticle> findPublishedSearchCandidates(
            UUID tenantId, int limit, int contentLength) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        int safeContentLength = Math.max(1, Math.min(contentLength, 4000));
        return articleMapper.selectList(new QueryWrapper<KnowledgeArticle>()
                .select("id", "tenant_id", "community_id", "title",
                        "LEFT(content, " + safeContentLength + ") AS content",
                        "category", "status", "updated_at")
                .eq("tenant_id", tenantId)
                .eq("status", "PUBLISHED")
                .orderByDesc("updated_at")
                .orderByAsc("id")
                .last("LIMIT " + safeLimit));
    }

    @Override
    public List<KnowledgeArticle> searchPublished(UUID tenantId, String keyword, int limit) {
        // 转义 LIKE 通配符（% 和 _）
        String escaped = keyword.replace("%", "\\%").replace("_", "\\_");
        String pattern = "%" + escaped + "%";

        return articleMapper.selectList(new LambdaQueryWrapper<KnowledgeArticle>()
                .eq(KnowledgeArticle::getTenantId, tenantId)
                .eq(KnowledgeArticle::getStatus, "PUBLISHED")
                .and(w -> w
                        .like(KnowledgeArticle::getTitle, pattern)
                        .or()
                        .like(KnowledgeArticle::getContent, pattern))
                .orderByDesc(KnowledgeArticle::getUpdatedAt)
                .last("LIMIT " + Math.min(limit, 10)));
    }
}
