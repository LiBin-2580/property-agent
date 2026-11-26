package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.dto.KnowledgeComparison;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class KnowledgeComparisonService {
    private static final Set<String> READERS = Set.of("ROLE-001", "ROLE-002", "ROLE-003");
    private final KnowledgeArticleRepository articles;
    private final InternalAccountQueryService accounts;

    public KnowledgeComparisonService(KnowledgeArticleRepository articles, InternalAccountQueryService accounts) {
        this.articles = articles;
        this.accounts = accounts;
    }

    public KnowledgeComparison.Options options(String keyword, long offset, int limit) {
        var scope = requireReader();
        if (offset < 0 || limit < 1 || limit > 100 || (keyword != null && keyword.length() > 200)) {
            throw invalid("关键词或分页参数不符合要求");
        }
        var tenant = scope.tenantId();
        var community = scope.communityId();
        long total = articles.countComparisonOptions(tenant, community, keyword);
        var items = articles.listComparisonOptions(tenant, community, keyword, offset, limit).stream()
                .map(a -> new KnowledgeComparison.Option(a.getId(), a.getTitle(), a.getCategory(),
                        a.getVersion(), a.getPublishedAt()))
                .toList();
        return new KnowledgeComparison.Options(items, total, offset, limit);
    }

    public KnowledgeComparison compare(UUID leftId, long leftVersion, UUID rightId, long rightVersion) {
        var scope = requireReader();
        if (leftId.equals(rightId) || leftVersion < 0 || rightVersion < 0) {
            throw invalid("请选择两个不同的已发布知识条目及其版本");
        }
        var pair = articles.findPublishedPair(scope.tenantId(), scope.communityId(), leftId, rightId);
        if (pair.size() != 2) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "无法查看所选发布来源，请重新选择");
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

    private TenantContext requireReader() {
        var scope = TenantContext.current();
        if (scope == null || scope.operatorId() == null || scope.communityId() == null || scope.tenantId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "请重新登录");
        }
        var roles = accounts.findActiveRolesInScope(scope.tenantId(), scope.communityId(), scope.operatorId());
        if (roles.stream().noneMatch(READERS::contains)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号没有知识读取权限");
        }
        return scope;
    }

    private static KnowledgeComparison.Source source(KnowledgeArticle article) {
        return new KnowledgeComparison.Source(article.getId(), article.getTitle(), article.getContent(),
                article.getCategory(), article.getVersion(), article.getPublishedAt());
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, detail);
    }
}
