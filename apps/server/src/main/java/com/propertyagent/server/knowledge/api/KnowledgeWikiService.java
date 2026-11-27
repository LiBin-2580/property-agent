package com.propertyagent.server.knowledge.api;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 客服受控两步式 LLM Wiki 导航门面（P018 §5.2，{@code wiki-index} / {@code wiki-read-pages}）。
 *
 * <p>所有方法都要求调用方显式传入服务端推导的 {@link WikiScope}：目录装配、章节读取与
 * 引用复核一律在 SQL 层按双域与受众裁剪，绝不接受请求体携带
 * {@code tenantId/communityId/audience/status/role}。</p>
 */
public interface KnowledgeWikiService {

    /** 单级目录（受 150 页 / 6000 token 预算约束）。 */
    String MODE_FLAT = "FLAT";
    /** 显式请求分类清单；响应沿用 {@link #MODE_CATEGORIES_REQUIRED} 载荷。 */
    String MODE_CATEGORIES = "CATEGORIES";
    /** 两级目录的第二级：按分类拉取页目录（必须提供 {@code category}）。 */
    String MODE_CATEGORY_PAGES = "CATEGORY_PAGES";
    /** 目录超预算时的响应模式，由服务端决定，不接受请求体指定。 */
    String MODE_CATEGORIES_REQUIRED = "CATEGORIES_REQUIRED";
    /** 内部 Agent（维修/追缴）单级目录超预算时的响应模式（不走二级分类递归，P018 Phase 3 Q9）。 */
    String MODE_BUDGET_EXCEEDED = "BUDGET_EXCEEDED";
    /** 内部外发关闭时的非错误跳过模式（P018 Phase 3 Q9）。 */
    String MODE_SKIPPED = "SKIPPED";
    /** 内部 Wiki 外发开关关闭跳过码。 */
    String SKIPPED_OUTBOUND_DISABLED = "INTERNAL_WIKI_OUTBOUND_DISABLED";

    /**
     * 读取当前 {@link WikiScope} 下的紧凑 Wiki 目录。
     *
     * @param scope    服务端推导的可信范围
     * @param mode     {@link #MODE_FLAT}、{@link #MODE_CATEGORIES} 或 {@link #MODE_CATEGORY_PAGES}
     * @param category 仅 {@link #MODE_CATEGORY_PAGES} 使用；空串代表“未分类”，null 为非法
     * @return 目录（{@code FLAT} 超 150 页或 6000 token 时自动降级为 {@code CATEGORIES_REQUIRED}）
     */
    WikiIndexResult index(WikiScope scope, String mode, String category);

    /**
     * 按页读取 1～3 张已发布知识页的章节与 1 跳强关联摘要提示。
     *
     * <p>总正文硬上限 12,000 字；超出时截断并标记 {@code truncated}。不属于当前双域、
     * 非 {@code PUBLISHED} 或不在 {@link WikiScope} 受众内的页面静默省略（不泄露存在性）。</p>
     */
    WikiPageContentResult readPages(WikiScope scope, List<UUID> pageIds);

    /**
     * 引用证据二次复核（{@code reply-message} TOCTOU 硬门禁）。
     *
     * <p>要求每个 {@code sectionId} 均归属当前双域、所在修订版等于页面
     * {@code published_version_id}、页面 {@code PUBLISHED} 且具备 {@link WikiScope} 受众；
     * 任一不满足抛出 {@code 409 KNOWLEDGE_EVIDENCE_INVALID}。</p>
     */
    void assertEvidenceSections(WikiScope scope, Collection<UUID> sectionIds);

    /** Wiki 目录结果；{@code pages} 与 {@code categories} 按模式二选一；内部外发关闭时 {@code skippedReason} 非空。 */
    record WikiIndexResult(
            String mode,
            int totalPages,
            List<WikiIndexPage> pages,
            List<WikiCategory> categories,
            String skippedReason) {
        public WikiIndexResult(
                String mode,
                int totalPages,
                List<WikiIndexPage> pages,
                List<WikiCategory> categories) {
            this(mode, totalPages, pages, categories, null);
        }
    }

    /** 目录中的单页摘要（不含正文，避免目录撑爆上下文）。 */
    record WikiIndexPage(
            UUID pageId,
            String title,
            String pageType,
            String category,
            String summary,
            List<String> aliases,
            List<String> headings,
            UUID supersededByPageId) {
    }

    /** 两级目录的分类项（{@code category} 空串代表未分类）。 */
    record WikiCategory(
            String category,
            int pageCount,
            List<String> sampleTitles) {
    }

    /** 章节读取结果；内部外发关闭时 {@code skippedReason} 非空。 */
    record WikiPageContentResult(
            List<WikiPageContent> pages,
            boolean truncated,
            String skippedReason) {
        public WikiPageContentResult(List<WikiPageContent> pages, boolean truncated) {
            this(pages, truncated, null);
        }
    }

    /** 单页已发布章节与 1 跳关联摘要。 */
    record WikiPageContent(
            UUID pageId,
            UUID versionId,
            String title,
            String category,
            List<WikiSection> sections,
            List<WikiLinkedHint> linkedHints) {
    }

    /** 最小引用单元（{@code anchor} 用于构造 {@code knowledge:{articleId}#{anchor}}）。 */
    record WikiSection(
            UUID sectionId,
            UUID versionId,
            UUID articleId,
            String anchor,
            String heading,
            List<String> headingPath,
            String content) {
    }

    /** {@code SUPERSEDES}（入向）/ {@code PREREQUISITE}（出向）的 1 跳摘要提示，≤300 字。 */
    record WikiLinkedHint(
            String relation,
            UUID targetPageId,
            String targetTitle,
            String summary) {
    }
}
