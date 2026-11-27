package com.propertyagent.server.knowledge.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiSearchPageRow;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiSectionRow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 知识库只读检索服务实现（@NamedInterface knowledge.api，供 {@code kb.article.search} 与沙盒调用）。
 *
 * <p>仅检索 PUBLISHED 状态的条目（BR-008），无依据返回空列表（不编造，FR-CS-005）。
 * P018 Phase 3 升级为检索当前 {@code PUBLISHED} 修订版与章节（title/summary/aliases/headings/section），
 * 并遵守小区级 {@code internal_wiki_outbound_enabled} 门禁。</p>
 */
@Service
@Transactional(readOnly = true)
public class KnowledgeSearchServiceImpl implements KnowledgeSearchService {

    private static final int MAX_LIMIT = 10;
    private static final int MAX_DIRECT_CANDIDATES = 50;
    private static final int MAX_CANDIDATES = 100;
    private static final int MAX_CANDIDATE_CONTENT_LENGTH = 4000;
    private static final int MAX_SNIPPET_LENGTH = 200;
    private static final ObjectMapper HEADINGS_MAPPER = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final int NGRAM_SIZE = 3;
    private static final int MIN_SHARED_NGRAMS = 3;
    private static final Set<String> ALLOWED_PAGE_TYPES =
            Set.of("FAQ", "POLICY", "SOP", "TROUBLESHOOTING", "GLOSSARY");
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
    private final KnowledgeWikiRepository wikiRepository;
    private final KnowledgeOutboundSettingsRepository outboundSettings;

    /** 兼容既有单测构造函数（仅测传统文章检索回退）。 */
    public KnowledgeSearchServiceImpl(KnowledgeArticleRepository articleRepository) {
        this(articleRepository, null, null);
    }

    @Autowired
    public KnowledgeSearchServiceImpl(
            KnowledgeArticleRepository articleRepository,
            KnowledgeWikiRepository wikiRepository,
            KnowledgeOutboundSettingsRepository outboundSettings) {
        this.articleRepository = articleRepository;
        this.wikiRepository = wikiRepository;
        this.outboundSettings = outboundSettings;
    }

    @Override
    public List<KnowledgeSearchResult> searchPublished(WikiScope scope, String keyword, int limit) {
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
                        truncateContent(article.getContent(), MAX_SNIPPET_LENGTH),
                        article.getCategory()))
                .collect(Collectors.toList());
    }

    @Override
    public StaffWikiSearchOutcome searchPublishedForStaff(
            UUID tenantId,
            UUID communityId,
            Set<String> activeRoles,
            String keyword,
            String pageType,
            int limit) {
        boolean internalEnabled = outboundSettings != null
                && outboundSettings.find(tenantId, communityId)
                        .map(KnowledgeOutboundSettingsRepository.Settings::internalWikiOutboundEnabled)
                        .orElse(false);
        WikiScope scope = internalEnabled
                ? WikiScope.internalStaff(tenantId, communityId, activeRoles)
                : WikiScope.internalStaffOwnerOnly(tenantId, communityId, activeRoles);
        List<WikiSearchHit> hits = searchPublishedWiki(scope, keyword, pageType, limit);
        return new StaffWikiSearchOutcome(hits, !internalEnabled);
    }

    @Override
    public List<WikiSearchHit> searchPublishedWiki(
            WikiScope scope, String keyword, String pageType, int limit) {
        if (scope == null || keyword == null || keyword.isBlank() || wikiRepository == null) {
            return List.of();
        }
        String normalizedPageType = pageType == null || pageType.isBlank() ? null : pageType.trim();
        if (normalizedPageType != null && !ALLOWED_PAGE_TYPES.contains(normalizedPageType)) {
            return List.of();
        }
        int safeLimit = Math.max(0, Math.min(limit, MAX_LIMIT));
        if (safeLimit == 0) {
            return List.of();
        }

        String trimmedKeyword = keyword.trim();
        List<ScoredWikiPage> selected = List.of();

        // 1. 先按全量 SQL ILIKE 直查已发布修订版与章节（不受 100 页扫描上限截断）
        List<WikiSearchPageRow> directPages = wikiRepository.searchDirectPublishedPages(
                scope, trimmedKeyword, normalizedPageType, MAX_DIRECT_CANDIDATES);
        if (!directPages.isEmpty()) {
            List<UUID> directIds = directPages.stream().map(WikiSearchPageRow::pageId).toList();
            Map<UUID, List<WikiSectionRow>> directSections = groupSections(
                    wikiRepository.listPublishedSectionsPreview(scope, directIds, MAX_CANDIDATE_CONTENT_LENGTH));
            List<ScoredWikiPage> direct = scoreDirectWikiMatches(directPages, directSections, trimmedKeyword);
            if (!direct.isEmpty()) {
                selected = direct.stream().limit(safeLimit).toList();
            }
        }

        // 2. 精确 SQL 无命中时，再做有界 n-gram 自然语言保守回退（章节正文由 SQL 侧 LEFT(..., 4000) 截断）
        if (selected.isEmpty()) {
            List<WikiSearchPageRow> fallbackPages =
                    wikiRepository.listPublishedSearchPages(scope, normalizedPageType, MAX_CANDIDATES);
            if (!fallbackPages.isEmpty()) {
                List<UUID> fallbackIds = fallbackPages.stream().map(WikiSearchPageRow::pageId).toList();
                Map<UUID, List<WikiSectionRow>> fallbackSections = groupSections(
                        wikiRepository.listPublishedSectionsPreview(
                                scope, fallbackIds, MAX_CANDIDATE_CONTENT_LENGTH));
                selected = scoreNgramWikiMatches(fallbackPages, fallbackSections, trimmedKeyword, safeLimit);
            }
        }
        if (selected.isEmpty()) {
            return List.of();
        }

        List<UUID> hitPageIds = selected.stream().map(s -> s.page().pageId()).toList();
        Map<UUID, List<String>> visibleAudiences = wikiRepository.findVisibleAudiences(scope, hitPageIds);

        return selected.stream()
                .map(hit -> toWikiSearchHit(hit, visibleAudiences.getOrDefault(hit.page().pageId(), List.of())))
                .toList();
    }

    private List<ScoredWikiPage> scoreDirectWikiMatches(
            List<WikiSearchPageRow> pages,
            Map<UUID, List<WikiSectionRow>> sectionsByPage,
            String keyword) {
        String needle = keyword.toLowerCase(Locale.ROOT);
        List<ScoredWikiPage> matches = new ArrayList<>();
        for (WikiSearchPageRow page : pages) {
            int score = 0;
            if (containsIgnoreCase(page.title(), needle)) {
                score += 40;
            }
            if (page.aliases() != null && page.aliases().stream().anyMatch(a -> containsIgnoreCase(a, needle))) {
                score += 35;
            }
            if (containsIgnoreCase(page.summary(), needle)) {
                score += 25;
            }
            if (parseHeadings(page.headingsJson()).stream().anyMatch(h -> containsIgnoreCase(h, needle))) {
                score += 20;
            }

            List<WikiSectionRow> sections = sectionsByPage.getOrDefault(page.pageId(), List.of());
            WikiSectionRow bestSection = null;
            int bestSectionScore = 0;
            for (WikiSectionRow section : sections) {
                int sScore = 0;
                if (containsIgnoreCase(section.heading(), needle)) {
                    sScore += 20;
                }
                if (containsIgnoreCase(section.content(), needle)) {
                    sScore += 10;
                }
                if (sScore > bestSectionScore) {
                    bestSectionScore = sScore;
                    bestSection = section;
                }
            }
            score += bestSectionScore;
            if (score > 0) {
                WikiSectionRow fallback = bestSection != null
                        ? bestSection
                        : (sections.isEmpty() ? null : sections.get(0));
                matches.add(new ScoredWikiPage(page, fallback, bestSection != null, score, needle));
            }
        }
        matches.sort(Comparator.comparingInt(ScoredWikiPage::score).reversed()
                .thenComparing(s -> nullToEmpty(s.page().category()))
                .thenComparing(s -> nullToEmpty(s.page().title()))
                .thenComparing(s -> s.page().pageId()));
        return matches;
    }

    private List<ScoredWikiPage> scoreNgramWikiMatches(
            List<WikiSearchPageRow> pages,
            Map<UUID, List<WikiSectionRow>> sectionsByPage,
            String keyword,
            int limit) {
        boolean paymentMethodQuery = containsAny(keyword, PAYMENT_METHOD_QUERY_MARKERS);
        Set<String> queryGrams = ngrams(keyword, paymentMethodQuery);
        if (queryGrams.isEmpty()) {
            return List.of();
        }
        List<ScoredWikiPage> ranked = new ArrayList<>();
        for (WikiSearchPageRow page : pages) {
            List<WikiSectionRow> sections = sectionsByPage.getOrDefault(page.pageId(), List.of());
            String fullText = buildWikiSearchableText(page, sections);
            if (!matchesPaymentFacet(keyword, fullText) || !sharesDomainAnchor(keyword, fullText)) {
                continue;
            }
            boolean normalizePaymentMethod = paymentMethodQuery && containsPaymentMethodEvidence(fullText);
            int score = overlap(queryGrams, ngrams(fullText, normalizePaymentMethod));
            if (score < MIN_SHARED_NGRAMS) {
                continue;
            }
            WikiSectionRow bestSection = pickBestNgramSection(sections, queryGrams, normalizePaymentMethod);
            ranked.add(new ScoredWikiPage(page, bestSection, bestSection != null, score, null));
        }
        ranked.sort(Comparator.comparingInt(ScoredWikiPage::score).reversed());
        if (ranked.isEmpty()) {
            return List.of();
        }
        if (ranked.size() > 1 && ranked.get(0).score() == ranked.get(1).score()) {
            return List.of();
        }
        return ranked.stream().limit(Math.min(limit, 1)).toList();
    }

    private WikiSectionRow pickBestNgramSection(
            List<WikiSectionRow> sections, Set<String> queryGrams, boolean normalizePaymentMethod) {
        if (sections.isEmpty()) {
            return null;
        }
        WikiSectionRow best = sections.get(0);
        int bestScore = -1;
        for (WikiSectionRow section : sections) {
            String text = nullToEmpty(section.heading()) + " " + nullToEmpty(section.content());
            int score = overlap(queryGrams, ngrams(text, normalizePaymentMethod));
            if (score > bestScore) {
                bestScore = score;
                best = section;
            }
        }
        return best;
    }

    private String buildWikiSearchableText(WikiSearchPageRow page, List<WikiSectionRow> sections) {
        StringBuilder sb = new StringBuilder();
        sb.append(nullToEmpty(page.title())).append(' ')
                .append(nullToEmpty(page.summary())).append(' ');
        if (page.aliases() != null) {
            for (String alias : page.aliases()) {
                sb.append(nullToEmpty(alias)).append(' ');
            }
        }
        for (String heading : parseHeadings(page.headingsJson())) {
            sb.append(heading).append(' ');
        }
        for (WikiSectionRow section : sections) {
            if (sb.length() >= MAX_CANDIDATE_CONTENT_LENGTH) {
                break;
            }
            sb.append(nullToEmpty(section.heading())).append(' ')
                    .append(nullToEmpty(section.content())).append(' ');
        }
        if (sb.length() > MAX_CANDIDATE_CONTENT_LENGTH) {
            return sb.substring(0, MAX_CANDIDATE_CONTENT_LENGTH);
        }
        return sb.toString();
    }

    private WikiSearchHit toWikiSearchHit(ScoredWikiPage hit, List<String> visibleAudiences) {
        WikiSearchPageRow page = hit.page();
        WikiSectionRow section = hit.section();
        String sectionHeading = section == null ? null : blankToNull(section.heading());
        String sectionAnchor = section == null ? null : blankToNull(section.anchor());

        String rawSnippet;
        if (hit.sectionMatched() && section != null && section.content() != null && !section.content().isBlank()) {
            rawSnippet = extractSectionSnippet(section.content(), hit.needle());
        } else if (page.summary() != null && !page.summary().isBlank()) {
            rawSnippet = boundedSnippet(page.summary(), MAX_SNIPPET_LENGTH);
        } else if (section != null && section.content() != null && !section.content().isBlank()) {
            rawSnippet = boundedSnippet(section.content(), MAX_SNIPPET_LENGTH);
        } else {
            rawSnippet = "";
        }

        return new WikiSearchHit(
                page.pageId(),
                nullToEmpty(page.title()),
                rawSnippet,
                page.category(),
                page.pageType(),
                page.revisionNo(),
                List.copyOf(visibleAudiences),
                sectionHeading,
                sectionAnchor);
    }

    private String extractSectionSnippet(String content, String lowerNeedle) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        if (content.length() <= MAX_SNIPPET_LENGTH || lowerNeedle == null || lowerNeedle.isBlank()) {
            return boundedSnippet(content, MAX_SNIPPET_LENGTH);
        }
        int idx = content.toLowerCase(Locale.ROOT).indexOf(lowerNeedle);
        if (idx <= 40) {
            return boundedSnippet(content, MAX_SNIPPET_LENGTH);
        }
        int start = Math.max(0, idx - 40);
        if (start > 0 && Character.isLowSurrogate(content.charAt(start))) {
            start++;
        }
        String prefix = start > 0 ? "..." : "";
        int remainingAfterPrefix = MAX_SNIPPET_LENGTH - prefix.length();
        boolean needsSuffix = start + remainingAfterPrefix < content.length();
        String suffix = needsSuffix ? "..." : "";
        int sliceLen = Math.max(0, remainingAfterPrefix - suffix.length());
        int end = Math.min(content.length(), start + sliceLen);
        if (end > start && end < content.length() && Character.isHighSurrogate(content.charAt(end - 1))) {
            end--;
        }
        return prefix + content.substring(start, end) + suffix;
    }

    /** 总长度严格不超过 {@code maxLength}（含省略号），并按码点边界截断。 */
    private static String boundedSnippet(String content, int maxLength) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        if (content.length() <= maxLength) {
            return content;
        }
        int cut = Math.max(0, maxLength - 3);
        if (cut > 0 && Character.isHighSurrogate(content.charAt(cut - 1))) {
            cut--;
        }
        return content.substring(0, cut) + "...";
    }

    private static List<String> parseHeadings(String headingsJson) {
        if (headingsJson == null || headingsJson.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = HEADINGS_MAPPER.readValue(headingsJson, STRING_LIST);
            return parsed == null ? List.of() : parsed;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static Map<UUID, List<WikiSectionRow>> groupSections(List<WikiSectionRow> rows) {
        Map<UUID, List<WikiSectionRow>> grouped = new LinkedHashMap<>();
        for (WikiSectionRow row : rows) {
            grouped.computeIfAbsent(row.pageId(), key -> new ArrayList<>()).add(row);
        }
        return grouped;
    }

    private static boolean containsIgnoreCase(String text, String lowerNeedle) {
        return text != null && !text.isEmpty() && text.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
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

    private record ScoredWikiPage(
            WikiSearchPageRow page,
            WikiSectionRow section,
            boolean sectionMatched,
            int score,
            String needle) {
    }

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
