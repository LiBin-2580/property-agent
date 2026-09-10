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
    public List<KnowledgeArticle> listArticles(UUID tenantId, String status, long offset, int limit) {
        LambdaQueryWrapper<KnowledgeArticle> wrapper = new LambdaQueryWrapper<KnowledgeArticle>()
                .eq(KnowledgeArticle::getTenantId, tenantId);
        if (status != null && !status.isBlank()) {
            wrapper.eq(KnowledgeArticle::getStatus, status);
        } else {
            // 假设 1：无 status 时仅返回 DRAFT/PUBLISHED（不含 DISABLED）
            wrapper.in(KnowledgeArticle::getStatus, "DRAFT", "PUBLISHED");
        }
        return articleMapper.selectList(wrapper
                .orderByDesc(KnowledgeArticle::getUpdatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset));
    }

    @Override
    public long countArticles(UUID tenantId, String status) {
        LambdaQueryWrapper<KnowledgeArticle> wrapper = new LambdaQueryWrapper<KnowledgeArticle>()
                .eq(KnowledgeArticle::getTenantId, tenantId);
        if (status != null && !status.isBlank()) {
            wrapper.eq(KnowledgeArticle::getStatus, status);
        } else {
            wrapper.in(KnowledgeArticle::getStatus, "DRAFT", "PUBLISHED");
        }
        return articleMapper.selectCount(wrapper);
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
