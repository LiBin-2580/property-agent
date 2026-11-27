package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeWikiService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiHintRow;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiIndexRow;
import com.propertyagent.server.knowledge.repository.KnowledgeWikiRepository.WikiSectionRow;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 客服受控两步式 LLM Wiki 导航实现（P018 §5.2）。
 *
 * <p>目录与章节一律来自 SQL + FORCE RLS 裁剪后的 {@link WikiScope} 结果；服务端只做
 * 确定性装配、预算裁剪与证据复核，不做语义检索，也不把时间新鲜度当作降权因子。</p>
 */
@Service
@Transactional(readOnly = true)
public class KnowledgeWikiServiceImpl implements KnowledgeWikiService {

    /** 单级目录页数上限。 */
    static final int MAX_INDEX_PAGES = 150;
    /** 单级目录 token 上限（按 2 字符/token 折算≈12,000 字符）。 */
    static final int MAX_INDEX_TOKENS = 6000;
    /** 目录预算折算系数：与 Spec “6000 token（约 12,000 字符）”一致。 */
    static final int CHARS_PER_TOKEN = 2;
    /** 单次读取页数上限（客服默认）。 */
    static final int MAX_READ_PAGES = 3;
    /** 单次返回章节正文硬上限（客服默认）。 */
    static final int MAX_READ_CHARS = 12_000;
    /** 维修/追缴单次读取页数上限（P018 Phase 3 Q6/Q9）。 */
    static final int INTERNAL_AGENT_MAX_READ_PAGES = 2;
    /** 维修/追缴单次返回章节正文硬上限（P018 Phase 3 Q6/Q9）。 */
    static final int INTERNAL_AGENT_MAX_READ_CHARS = 4_000;
    /** 关联摘要提示单条上限。 */
    static final int MAX_HINT_CHARS = 300;
    /** 每页最多附带的关联提示条数（每个关系至多 1 条）。 */
    static final int MAX_HINTS_PER_PAGE = 2;
    /** 两级目录分类样例标题数量。 */
    static final int CATEGORY_SAMPLE_TITLES = 3;

    private final KnowledgeWikiRepository repository;
    private final KnowledgeOutboundSettingsRepository outboundSettings;
    private final ObjectMapper objectMapper;

    public KnowledgeWikiServiceImpl(
            KnowledgeWikiRepository repository,
            KnowledgeOutboundSettingsRepository outboundSettings,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.outboundSettings = outboundSettings;
        this.objectMapper = objectMapper;
    }

    @Override
    public WikiIndexResult index(WikiScope scope, String mode, String category) {
        boolean internalAgent = scope.callerType() == WikiScope.CallerType.INTERNAL_AGENT;
        if (internalAgent) {
            if (!isInternalWikiOutboundEnabled(scope.tenantId(), scope.communityId())) {
                return new WikiIndexResult(MODE_SKIPPED, 0, List.of(), List.of(),
                        SKIPPED_OUTBOUND_DISABLED);
            }
            if (!MODE_FLAT.equals(mode)) {
                throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                        "维修/追缴 Wiki 目录仅支持 FLAT 模式");
            }
        }
        List<WikiIndexRow> rows = repository.listPublishedPages(scope);
        if (MODE_CATEGORY_PAGES.equals(mode)) {
            // 第二级目录只承载单个分类，天然有界；预算降级只在单级 FLAT 判定。
            if (category == null) {
                throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                        "CATEGORY_PAGES 必须提供 category");
            }
            List<WikiIndexRow> filtered = rows.stream()
                    .filter(row -> category.equals(normalizeCategory(row.category())))
                    .toList();
            List<WikiIndexPage> pages = toIndexPages(scope, filtered);
            return new WikiIndexResult(MODE_CATEGORY_PAGES, pages.size(), pages, List.of());
        }
        if (MODE_CATEGORIES.equals(mode)) {
            return new WikiIndexResult(MODE_CATEGORIES_REQUIRED, rows.size(), List.of(),
                    toCategories(rows));
        }
        if (!MODE_FLAT.equals(mode)) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "未知 Wiki 目录模式: " + mode);
        }
        List<WikiIndexPage> pages = toIndexPages(scope, rows);
        WikiIndexResult flat = new WikiIndexResult(MODE_FLAT, rows.size(), pages, List.of());
        // 超页数预算或序列化后超 token 预算：客服降级为两级目录，维修/追缴直接返 BUDGET_EXCEEDED。
        if (rows.size() > MAX_INDEX_PAGES || estimateTokens(flat) > MAX_INDEX_TOKENS) {
            if (internalAgent) {
                return new WikiIndexResult(MODE_BUDGET_EXCEEDED, rows.size(), List.of(), List.of());
            }
            return new WikiIndexResult(MODE_CATEGORIES_REQUIRED, rows.size(), List.of(),
                    toCategories(rows));
        }
        return flat;
    }

    @Override
    public WikiPageContentResult readPages(WikiScope scope, List<UUID> pageIds) {
        boolean internalAgent = scope.callerType() == WikiScope.CallerType.INTERNAL_AGENT;
        if (internalAgent && !isInternalWikiOutboundEnabled(scope.tenantId(), scope.communityId())) {
            return new WikiPageContentResult(List.of(), false, SKIPPED_OUTBOUND_DISABLED);
        }
        int maxPages = internalAgent ? INTERNAL_AGENT_MAX_READ_PAGES : MAX_READ_PAGES;
        int maxChars = internalAgent ? INTERNAL_AGENT_MAX_READ_CHARS : MAX_READ_CHARS;
        List<UUID> distinct = new ArrayList<>(new LinkedHashSet<>(pageIds));
        if (distinct.isEmpty() || distinct.size() > maxPages) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "pageIds 必须为 1～" + maxPages + " 个去重页面");
        }
        List<WikiSectionRow> rows = repository.listPublishedSections(scope, distinct);
        Map<UUID, List<WikiSectionRow>> grouped = new LinkedHashMap<>();
        for (WikiSectionRow row : rows) {
            grouped.computeIfAbsent(row.pageId(), key -> new ArrayList<>()).add(row);
        }
        Map<UUID, List<WikiLinkedHint>> hints = hintsByPage(scope, distinct);

        // 预算按“返回字段字符总量”计算（标题/分类/锚点/标题路径/正文/关联提示），
        // 只有确实截断或省略时才置 truncated，避免刚好用满预算被误报。
        int remaining = maxChars;
        boolean truncated = false;
        boolean stopped = false;
        List<WikiPageContent> pages = new ArrayList<>();
        for (UUID pageId : distinct) {
            List<WikiSectionRow> pageRows = grouped.get(pageId);
            if (pageRows == null || pageRows.isEmpty()) {
                // 已停用 / 移出受众 / 跨域：静默省略，不泄露目标存在性。
                continue;
            }
            WikiSectionRow first = pageRows.get(0);
            List<WikiLinkedHint> pageHints = hints.getOrDefault(pageId, List.of());
            int pageMetadata = chars(first.title()) + chars(first.category())
                    + pageHints.stream()
                            .mapToInt(hint -> chars(hint.targetTitle()) + chars(hint.summary()))
                            .sum();
            if (pageMetadata >= remaining) {
                truncated = true;
                break;
            }
            remaining -= pageMetadata;
            List<WikiSection> sections = new ArrayList<>();
            for (WikiSectionRow row : pageRows) {
                int sectionMetadata = chars(row.anchor()) + chars(row.heading())
                        + row.headingPath().stream().mapToInt(KnowledgeWikiServiceImpl::chars).sum();
                if (sectionMetadata >= remaining) {
                    truncated = true;
                    stopped = true;
                    break;
                }
                remaining -= sectionMetadata;
                String content = row.content() == null ? "" : row.content();
                if (content.length() > remaining) {
                    content = truncateByCodePoint(content, remaining);
                    truncated = true;
                    stopped = true;
                }
                remaining -= content.length();
                sections.add(new WikiSection(row.sectionId(), row.versionId(), row.pageId(),
                        row.anchor(), row.heading(), row.headingPath(), content));
                if (stopped) {
                    break;
                }
            }
            if (!sections.isEmpty()) {
                pages.add(new WikiPageContent(pageId, first.versionId(), first.title(),
                        first.category(), sections, pageHints));
            }
            if (stopped) {
                break;
            }
        }
        return new WikiPageContentResult(pages, truncated);
    }

    @Override
    public void assertEvidenceSections(WikiScope scope, Collection<UUID> sectionIds) {
        if (sectionIds == null || sectionIds.isEmpty()) {
            throw new BusinessException("KNOWLEDGE_EVIDENCE_INVALID", HttpStatus.CONFLICT,
                    "回答必须引用至少一个已发布知识章节");
        }
        Set<UUID> distinct = new HashSet<>(sectionIds);
        Set<UUID> valid = repository.findEvidenceSectionIds(scope, distinct);
        if (!valid.containsAll(distinct)) {
            throw new BusinessException("KNOWLEDGE_EVIDENCE_INVALID", HttpStatus.CONFLICT,
                    "引用章节已失效（页面停用、修订版变更或受众调整）");
        }
    }

    private boolean isInternalWikiOutboundEnabled(UUID tenantId, UUID communityId) {
        return outboundSettings.find(tenantId, communityId)
                .map(KnowledgeOutboundSettingsRepository.Settings::internalWikiOutboundEnabled)
                .orElse(false);
    }

    private List<WikiIndexPage> toIndexPages(WikiScope scope, List<WikiIndexRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, UUID> superseded = repository.findSupersededByPageIds(scope,
                rows.stream().map(WikiIndexRow::pageId).toList());
        return rows.stream()
                .map(row -> new WikiIndexPage(
                        row.pageId(),
                        nullToEmpty(row.title()),
                        row.pageType(),
                        normalizeCategory(row.category()),
                        nullToEmpty(row.summary()),
                        row.aliases(),
                        parseHeadings(row.headingsJson()),
                        superseded.get(row.pageId())))
                .toList();
    }

    private List<WikiCategory> toCategories(List<WikiIndexRow> rows) {
        Map<String, List<WikiIndexRow>> grouped = new LinkedHashMap<>();
        for (WikiIndexRow row : rows) {
            grouped.computeIfAbsent(normalizeCategory(row.category()), key -> new ArrayList<>()).add(row);
        }
        List<WikiCategory> categories = new ArrayList<>(grouped.size());
        grouped.forEach((category, pages) -> categories.add(new WikiCategory(
                category,
                pages.size(),
                pages.stream()
                        .limit(CATEGORY_SAMPLE_TITLES)
                        .map(row -> nullToEmpty(row.title()))
                        .toList())));
        return categories;
    }

    private Map<UUID, List<WikiLinkedHint>> hintsByPage(WikiScope scope, List<UUID> pageIds) {
        Map<UUID, List<WikiLinkedHint>> grouped = new LinkedHashMap<>();
        for (WikiHintRow row : repository.listLinkedHints(scope, pageIds)) {
            List<WikiLinkedHint> hints = grouped.computeIfAbsent(row.sourcePageId(),
                    key -> new ArrayList<>());
            // 每个关系至多 1 条（SUPERSEDES 优先保留），总条数受 MAX_HINTS_PER_PAGE 约束。
            if (hints.size() >= MAX_HINTS_PER_PAGE
                    || hints.stream().anyMatch(hint -> hint.relation().equals(row.relation()))) {
                continue;
            }
            hints.add(new WikiLinkedHint(row.relation(), row.targetPageId(),
                    nullToEmpty(row.targetTitle()),
                    truncateByCodePoint(nullToEmpty(row.targetSummary()), MAX_HINT_CHARS)));
        }
        return grouped;
    }

    /**
     * 目录 token 估算：序列化后的字符数按 2 字符/token 折算（Spec §5.2 预算口径）。
     */
    private int estimateTokens(WikiIndexResult result) {
        int characters = objectMapper.writeValueAsString(result).length();
        return (characters + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
    }

    private List<String> parseHeadings(String headingsJson) {
        if (headingsJson == null || headingsJson.isBlank()) {
            return List.of();
        }
        try {
            List<String> headings = objectMapper.readValue(headingsJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            return headings == null ? List.of() : headings;
        } catch (RuntimeException ignored) {
            // 目录装配不应因历史脏数据失败：缺失标题索引仅降低导航质量。
            return List.of();
        }
    }

    private static String normalizeCategory(String category) {
        return category == null ? "" : category;
    }

    private static int chars(String value) {
        return value == null ? 0 : value.length();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 按码点截断，避免把代理对截成半个字符。 */
    private static String truncateByCodePoint(String value, int maxChars) {
        if (value.length() <= maxChars) {
            return value;
        }
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }
}
