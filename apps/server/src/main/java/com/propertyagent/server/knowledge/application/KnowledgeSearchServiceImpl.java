package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 知识库只读检索服务实现（@NamedInterface knowledge.api，供 agentKnowledgeSearch 工具调用）。
 *
 * <p>仅检索 PUBLISHED 状态的条目（BR-008），无依据返回空列表（不编造，FR-CS-005）。</p>
 */
@Service
@Transactional(readOnly = true)
public class KnowledgeSearchServiceImpl implements KnowledgeSearchService {

    private final KnowledgeArticleRepository articleRepository;

    public KnowledgeSearchServiceImpl(KnowledgeArticleRepository articleRepository) {
        this.articleRepository = articleRepository;
    }

    @Override
    public List<KnowledgeSearchResult> searchPublished(UUID tenantId, String keyword, int limit) {
        List<KnowledgeArticle> articles = articleRepository.searchPublished(tenantId, keyword, limit);

        return articles.stream()
                .map(article -> new KnowledgeSearchResult(
                        article.getId(),
                        article.getTitle(),
                        truncateContent(article.getContent(), 200),
                        article.getCategory()))
                .collect(Collectors.toList());
    }

    /**
     * 截断内容为摘要（最多 maxLength 字符）。
     */
    private String truncateContent(String content, int maxLength) {
        if (content == null) {
            return "";
        }
        if (content.length() <= maxLength) {
            return content;
        }
        return content.substring(0, maxLength) + "...";
    }
}
