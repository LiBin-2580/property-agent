package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库只读检索服务实现（@NamedInterface knowledge.api，供 agentKnowledgeSearch 工具调用）。
 *
 * <p>仅检索 PUBLISHED 状态的条目（BR-008），无依据返回空列表（不编造，FR-CS-005）。
 * P018 §5.1：检索必须显式传入服务端推导的 {@link WikiScope}，不再接受裸 Tenant，
 * 结果按调用方可见受众与库内活角色裁剪。</p>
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
    private static final List<String> PAYMENT_SYNONYMS = List.of(
            "如何缴纳", "怎样缴纳", "怎么缴纳",
            "如何缴费", "怎样缴费", "怎么缴费",
            "如何支付", "怎样支付", "怎么支付",
            "如何交", "怎样交", "怎么交",
            "如何缴", "怎样缴", "怎么缴",
            "缴纳", "支付", "交费");
    private static final List<String> PAYMENT_METHOD_QUERY_MARKERS = List.of(
            "如何缴纳", "怎样缴纳", "怎么缴纳",
            "如何缴费", "怎样缴费", "怎么缴费",
            "如何支付", "怎样支付", "怎么支付",
            "如何交", "怎样交", "怎么交",
            "如何缴", "怎样缴", "怎么缴",
            "去哪交", "哪里交", "在哪里交",
            "缴纳方式", "缴费方式", "支付方式", "付款方式",
            "缴纳渠道", "缴费渠道", "支付渠道", "付款渠道");
    private static final List<String> PAYMENT_METHOD_ARTICLE_MARKERS = List.of(
            "缴纳方式", "缴费方式", "支付方式", "付款方式",
            "缴纳渠道", "缴费渠道", "支付渠道", "付款渠道",
            "线上缴纳", "线下缴纳", "在线缴纳", "现场缴纳");
    private static final List<String> PAYMENT_RECORD_MARKERS = List.of(
            "缴费记录", "缴纳记录", "支付记录", "付款记录",
            "缴费凭证", "支付凭证", "缴费明细", "付款明细");
    private static final List<String> PAYMENT_STATUS_MARKERS = List.of(
            "缴费状态", "缴纳状态", "支付状态", "付款状态",
            "是否已缴", "是否缴费", "是否支付", "有没有缴费", "有没有支付");

    private final KnowledgeArticleRepository articleRepository;

    public KnowledgeSearchServiceImpl(KnowledgeArticleRepository articleRepository) {
        this.articleRepository = articleRepository;
    }

    @Override
    public List<KnowledgeSearchResult> searchPublished(WikiScope scope, String keyword, int limit) {
        // 无查询词或次数上限为 0 时直接返回空集：不编造依据，也不做无界候选扫描。
        if (scope == null || keyword == null || keyword.isBlank()) {
            return List.of();
        }
        int safeLimit = Math.max(0, Math.min(limit, MAX_LIMIT));
        if (safeLimit == 0) {
            return List.of();
        }

        List<KnowledgeArticle> articles = articleRepository.searchPublished(scope, keyword, safeLimit);
        if (articles.isEmpty()) {
            articles = rankNaturalLanguageMatches(
                    articleRepository.findPublishedSearchCandidates(
                            scope, MAX_CANDIDATES, MAX_CANDIDATE_CONTENT_LENGTH),
                    keyword,
                    safeLimit);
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
        boolean paymentMethodQuery = containsAny(keyword, PAYMENT_METHOD_QUERY_MARKERS);
        Set<String> queryGrams = ngrams(keyword, paymentMethodQuery);
        if (queryGrams.isEmpty()) {
            return List.of();
        }

        int safeLimit = Math.max(0, Math.min(limit, MAX_LIMIT));
        List<ScoredArticle> ranked = candidates.stream()
                .map(article -> {
                    String articleText = searchableText(article);
                    if (!matchesPaymentFacet(keyword, articleText)) {
                        return new ScoredArticle(article, 0);
                    }
                    boolean normalizePaymentMethod = paymentMethodQuery
                            && containsPaymentMethodEvidence(articleText);
                    return new ScoredArticle(article,
                            overlap(queryGrams, ngrams(articleText, normalizePaymentMethod)));
                })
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
        return ngrams(value, false);
    }

    private Set<String> ngrams(String value, boolean normalizePaymentMethod) {
        if (value == null) {
            return Set.of();
        }
        String normalized = (normalizePaymentMethod ? normalizeSearchText(value) : value)
                .toLowerCase(Locale.ROOT)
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

    private boolean matchesPaymentFacet(String keyword, String articleText) {
        if (containsAny(keyword, PAYMENT_METHOD_QUERY_MARKERS)
                && !containsPaymentMethodEvidence(articleText)) {
            return false;
        }
        if (containsAny(keyword, PAYMENT_RECORD_MARKERS)
                && !containsAny(articleText, PAYMENT_RECORD_MARKERS)) {
            return false;
        }
        return !containsAny(keyword, PAYMENT_STATUS_MARKERS)
                || containsAny(articleText, PAYMENT_STATUS_MARKERS);
    }

    private boolean containsPaymentMethodEvidence(String articleText) {
        if (containsAny(articleText, PAYMENT_METHOD_ARTICLE_MARKERS)) {
            return true;
        }
        return articleText.contains("可通过")
                && PAYMENT_SYNONYMS.stream().anyMatch(articleText::contains);
    }

    private boolean containsAny(String value, List<String> markers) {
        if (value == null) {
            return false;
        }
        return markers.stream().anyMatch(value::contains);
    }

    /**
     * 把常见中文缴费问法归一为同一检索词，但不改变三元组阈值、主题锚点
     * 与唯一领先约束，避免仅凭“物业费”主题词命中计费说明等无关条目。
     */
    private String normalizeSearchText(String value) {
        String normalized = value;
        for (String synonym : PAYMENT_SYNONYMS) {
            normalized = normalized.replace(synonym, "缴费");
        }
        return normalized;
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
