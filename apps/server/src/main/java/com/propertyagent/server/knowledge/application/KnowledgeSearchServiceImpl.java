package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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

    private static final int MAX_LIMIT = 10;
    private static final int MAX_CANDIDATES = 100;
    private static final int MAX_CANDIDATE_CONTENT_LENGTH = 4000;
    private static final int NGRAM_SIZE = 3;
    private static final int MIN_SHARED_NGRAMS = 3;
    private static final List<String> DOMAIN_ANCHORS = List.of(
            "物业费", "停车", "漏水", "报修", "电梯", "燃气", "火灾", "缴费", "账单");

    private final KnowledgeArticleRepository articleRepository;

    public KnowledgeSearchServiceImpl(KnowledgeArticleRepository articleRepository) {
        this.articleRepository = articleRepository;
    }

    @Override
    public List<KnowledgeSearchResult> searchPublished(UUID tenantId, String keyword, int limit) {
        List<KnowledgeArticle> articles = articleRepository.searchPublished(tenantId, keyword, limit);
        if (articles.isEmpty()) {
            articles = rankNaturalLanguageMatches(
                    articleRepository.findPublishedSearchCandidates(
                            tenantId, MAX_CANDIDATES, MAX_CANDIDATE_CONTENT_LENGTH),
                    keyword,
                    limit);
        }

        return articles.stream()
                .map(article -> new KnowledgeSearchResult(
                        article.getId(),
                        article.getTitle(),
                        truncateContent(article.getContent(), 200),
                        article.getCategory()))
                .collect(Collectors.toList());
    }

    /**
     * 整句咨询通常不会原样出现在知识条目中。精确 LIKE 无结果时，以中文/字母数字
     * 三元组重叠做保守回退；至少三个不同三元组且通过业务主题锚点、只有一个最高分候选才返回，
     * 否则交由人工处理。
     */
    private List<KnowledgeArticle> rankNaturalLanguageMatches(
            List<KnowledgeArticle> candidates, String keyword, int limit) {
        Set<String> queryGrams = ngrams(keyword);
        if (queryGrams.isEmpty()) {
            return List.of();
        }

        int safeLimit = Math.max(0, Math.min(limit, MAX_LIMIT));
        List<ScoredArticle> ranked = candidates.stream()
                .map(article -> new ScoredArticle(article,
                        overlap(queryGrams, ngrams(searchableText(article)))))
                // 三个三元组足以覆盖真实短中文标题；若问题含明确业务词，候选
                // 必须同时包含该词，避免“物业费”问题误命中停车条目。
                .filter(scored -> scored.score() >= MIN_SHARED_NGRAMS)
                .filter(scored -> sharesDomainAnchor(keyword, searchableText(scored.article())))
                .sorted((left, right) -> Integer.compare(right.score(), left.score()))
                .toList();
        if (ranked.isEmpty()) {
            return List.of();
        }
        if (ranked.size() > 1 && ranked.get(0).score() == ranked.get(1).score()) {
            return List.of();
        }

        // 回退只采用唯一领先候选；多主题或并列结果降级人工，不把近似条目当依据。
        return ranked.stream()
                .limit(Math.min(safeLimit, 1))
                .map(ScoredArticle::article)
                .toList();
    }

    private boolean sharesDomainAnchor(String keyword, String articleText) {
        for (String anchor : DOMAIN_ANCHORS) {
            if (keyword.contains(anchor)) {
                return articleText.contains(anchor);
            }
        }
        return true;
    }

    private String searchableText(KnowledgeArticle article) {
        String title = article.getTitle() == null ? "" : article.getTitle();
        String content = article.getContent() == null ? "" : article.getContent();
        return title + " " + content;
    }

    private Set<String> ngrams(String value) {
        if (value == null) {
            return Set.of();
        }
        String normalized = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
        if (normalized.length() < NGRAM_SIZE) {
            return Set.of();
        }

        Set<String> grams = new HashSet<>();
        for (int index = 0; index <= normalized.length() - NGRAM_SIZE; index++) {
            grams.add(normalized.substring(index, index + NGRAM_SIZE));
        }
        return grams;
    }

    private int overlap(Set<String> queryGrams, Set<String> articleGrams) {
        int matches = 0;
        for (String gram : queryGrams) {
            if (articleGrams.contains(gram)) {
                matches++;
            }
        }
        return matches;
    }

    private record ScoredArticle(KnowledgeArticle article, int score) {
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
