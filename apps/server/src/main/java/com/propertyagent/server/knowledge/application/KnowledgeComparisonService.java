package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.dto.KnowledgeComparison;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * 制度对照服务（契约 listKnowledgeComparisonOptions / compareKnowledgeArticles）。
 *
 * <p>P018 §5.1：可见性由 {@link KnowledgeReadAccessService#resolve()} 推导的库内活角色决定，
 * 列表与对照一律按 {@code access.visibilityAudiencesCsv()/visibilityRolesCsv()} 收窄；
 * 对照在读取两份发布版本后再逐页校验受众，任何一页不可见都返回同一个 404，
 * 隐藏目标存在性且不回显标题/正文。</p>
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class KnowledgeComparisonService {
    private final KnowledgeArticleRepository articles;
    private final KnowledgeAudienceRepository audiences;
    private final KnowledgeReadAccessService readAccess;

    public KnowledgeComparisonService(KnowledgeArticleRepository articles,
                                      KnowledgeAudienceRepository audiences,
                                      KnowledgeReadAccessService readAccess) {
        this.articles = articles;
        this.audiences = audiences;
        this.readAccess = readAccess;
    }

    public KnowledgeComparison.Options options(String keyword, long offset, int limit) {
        var access = readAccess.resolve();
        if (offset < 0 || limit < 1 || limit > 100 || (keyword != null && keyword.length() > 200)) {
            throw invalid("关键词或分页参数不符合要求");
        }
        var tenant = access.context().tenantId();
        var community = access.context().communityId();
        String visibleAudiences = access.visibilityAudiencesCsv();
        String visibleRoles = access.visibilityRolesCsv();
        long total = articles.countComparisonOptions(tenant, community, keyword,
                visibleAudiences, visibleRoles);
        var items = articles.listComparisonOptions(tenant, community, keyword,
                        visibleAudiences, visibleRoles, offset, limit).stream()
                .map(a -> new KnowledgeComparison.Option(a.getId(), a.getTitle(), a.getCategory(),
                        a.getVersion(), a.getPublishedAt()))
                .toList();
        return new KnowledgeComparison.Options(items, total, offset, limit);
    }

    public KnowledgeComparison compare(UUID leftId, long leftVersion, UUID rightId, long rightVersion) {
        var access = readAccess.resolve();
        if (leftId.equals(rightId) || leftVersion < 0 || rightVersion < 0) {
            throw invalid("请选择两个不同的已发布知识条目及其版本");
        }
        var tenant = access.context().tenantId();
        var community = access.context().communityId();
        var pair = articles.findPublishedPair(tenant, community, leftId, rightId);
        if (pair.size() != 2) {
            throw hiddenSource();
        }
        // 可见性判定先于版本校验：无权页面与不存在页面返回同一 404。
        for (KnowledgeArticle article : pair) {
            if (!readAccess.canView(access, audiences.list(tenant, community, article.getId()))) {
                throw hiddenSource();
            }
        }
        var left = pair.get(0).getId().equals(leftId) ? pair.get(0) : pair.get(1);
        var right = pair.get(0).getId().equals(rightId) ? pair.get(0) : pair.get(1);
        if (left.getVersion() != leftVersion || right.getVersion() != rightVersion) {
            throw new BusinessException("KNOWLEDGE_SOURCE_CHANGED", HttpStatus.CONFLICT,
                    "所选发布版本已变化，请重新核对来源");
        }
        // The knowledge domain stores publication facts, without a supersession or applicability relation.
        return new KnowledgeComparison(source(left), source(right), Instant.now(), "MANUAL_CONFIRMATION_REQUIRED");
    }

    private static BusinessException hiddenSource() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "无法查看所选发布来源，请重新选择");
    }

    private static KnowledgeComparison.Source source(KnowledgeArticle article) {
        return new KnowledgeComparison.Source(article.getId(), article.getTitle(), article.getContent(),
                article.getCategory(), article.getVersion(), article.getPublishedAt());
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, detail);
    }
}
