package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeWikiService;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiCategory;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiIndexPage;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiIndexResult;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiLinkedHint;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiPageContent;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiPageContentResult;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeGapRedactor;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.CandidatePage;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.LinkedHintItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.SourceItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.Timings;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * ROLE-001 检索调试沙盒编排服务（P018 Phase 2，Q6/Q11）。
 *
 * <p>物理零业务副作用：不建会话、不发消息、不建人工工单、不写 {@code knowledge_gap}；
 * 限流通过 PostgreSQL 双域 {@code pg_advisory_xact_lock} 与脱敏审计留痕原子扣减，多实例一致且
 * 不在慢 LLM 调用期间占用数据库连接；全流程受 ≤25s 总超时预算约束。</p>
 */
@Service
public class KnowledgeRetrievalSandboxApplicationService {

    static final String AUDIT_ACTION = "KNOWLEDGE_RETRIEVAL_SANDBOX_RUN";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long TOTAL_DEADLINE_MS = 25_000L;
    private static final long MIN_STEP_BUDGET_MS = 500L;

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetrievalSandboxApplicationService.class);

    private final KnowledgeWikiService wiki;
    private final KnowledgeSandboxRuntimeClient runtime;
    private final KnowledgeReadAccessService readAccess;
    private final AuditEventService auditEvents;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final int perMinuteLimit;
    private final int perDayLimit;

    public KnowledgeRetrievalSandboxApplicationService(
            KnowledgeWikiService wiki,
            KnowledgeSandboxRuntimeClient runtime,
            KnowledgeReadAccessService readAccess,
            AuditEventService auditEvents,
            JdbcTemplate jdbc,
            TransactionTemplate transactions,
            @Value("${app.knowledge.sandbox.per-minute-limit:5}") int perMinuteLimit,
            @Value("${app.knowledge.sandbox.per-day-limit:50}") int perDayLimit) {
        this.wiki = wiki;
        this.runtime = runtime;
        this.readAccess = readAccess;
        this.auditEvents = auditEvents;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.perMinuteLimit = perMinuteLimit;
        this.perDayLimit = perDayLimit;
    }

    public KnowledgeRetrievalSandboxResponse run(KnowledgeRetrievalSandboxRequest request) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可使用检索调试沙盒").context();
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "请输入测试问题");
        }
        String question = request.question().trim();
        reserveQuotaAndAudit(ctx, question);
        long startNs = System.nanoTime();
        return executeDryRun(ctx, question, startNs);
    }

    /**
     * 通过 PostgreSQL 双域咨询锁串行核验 5 次/分钟、50 次/日限流并同事务落脱敏审计占位，
     * 提交后释放锁与 DB 连接，避免在 LLM HTTP 等待期间持锁。
     */
    private void reserveQuotaAndAudit(TenantContext ctx, String question) {
        String redacted = KnowledgeGapRedactor.redact(question);
        String summary = redacted.length() <= 120 ? redacted : redacted.substring(0, 120);
        transactions.executeWithoutResult(status -> {
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text), 7))",
                    ps -> ps.setString(1, ctx.tenantId() + ":" + ctx.communityId()),
                    rs -> {
                    });
            Instant now = Instant.now();
            long minuteCount = auditEvents.countRecentByAction(
                    ctx.tenantId(), ctx.communityId(), AUDIT_ACTION, now.minus(Duration.ofMinutes(1)));
            Instant dayStart = ZonedDateTime.ofInstant(now, SHANGHAI).toLocalDate()
                    .atStartOfDay(SHANGHAI).toInstant();
            long dayCount = auditEvents.countRecentByAction(
                    ctx.tenantId(), ctx.communityId(), AUDIT_ACTION, dayStart);
            if (minuteCount >= perMinuteLimit || dayCount >= perDayLimit) {
                throw new BusinessException("SANDBOX_RATE_LIMIT_EXCEEDED", HttpStatus.TOO_MANY_REQUESTS,
                        "检索调试沙盒调用过于频繁，请稍后再试");
            }
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("audience", "OWNER");
            context.put("questionSummary", summary);
            auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                    now, AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                    ctx.operatorId(), null, null, AUDIT_ACTION, "L1", "knowledge_sandbox", ctx.communityId(),
                    null, "STARTED", AuditEventService.RESULT_SUCCESS, null, null, context));
        });
    }

    private KnowledgeRetrievalSandboxResponse executeDryRun(TenantContext ctx, String question, long startNs) {
        WikiScope scope = WikiScope.customerService(ctx.tenantId(), ctx.communityId());
        long indexStart = System.nanoTime();
        WikiIndexResult flat = wiki.index(scope, KnowledgeWikiService.MODE_FLAT, null);
        long indexMs = elapsedMs(indexStart);
        String catalogMode = flat.mode();
        int totalPages = flat.totalPages();

        if (totalPages == 0) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", "NO_MATCH", catalogMode, 0, List.of(), List.of(),
                    "当前小区暂无已发布且对业主开放的知识页", List.of(), false, null, "", List.of(),
                    false, null, null, new Timings(indexMs, 0, 0, 0, elapsedMs(startNs)));
        }

        List<String> selectedCategories = List.of();
        List<WikiIndexPage> catalog = flat.pages();
        long navigateMs = 0;

        if (KnowledgeWikiService.MODE_CATEGORIES_REQUIRED.equals(catalogMode)) {
            int budgetMs = remainingBudgetMs(startNs);
            if (budgetMs < MIN_STEP_BUDGET_MS) {
                return degradedTimeout(catalogMode, totalPages, selectedCategories, List.of(), "",
                        List.of(), false, indexMs, navigateMs, 0, 0, startNs);
            }
            long catStart = System.nanoTime();
            KnowledgeSandboxRuntimeClient.NavigateResult catResult;
            try {
                catResult = runtime.navigate(new KnowledgeSandboxRuntimeClient.NavigateRequest(
                        "SELECT_CATEGORIES",
                        question,
                        flat.categories().stream().map(KnowledgeRetrievalSandboxApplicationService::toCategoryPayload).toList(),
                        List.of()), budgetMs);
            } catch (KnowledgeSandboxRuntimeClient.SandboxRuntimeException ex) {
                return new KnowledgeRetrievalSandboxResponse(
                        "OWNER", "DEGRADED", catalogMode, totalPages, List.of(), List.of(), "",
                        List.of(), false, null, "", List.of(), false, ex.errorCode(), ex.getMessage(),
                        new Timings(indexMs, elapsedMs(catStart), 0, 0, elapsedMs(startNs)));
            }
            navigateMs += elapsedMs(catStart);
            if (!"MATCHED".equals(catResult.matchStatus()) || catResult.selectedCategories().isEmpty()) {
                return new KnowledgeRetrievalSandboxResponse(
                        "OWNER", "NO_MATCH", catalogMode, totalPages, List.of(), List.of(),
                        nonNull(catResult.reason()), List.of(), false, null, "", List.of(),
                        false, null, null, new Timings(indexMs, navigateMs, 0, 0, elapsedMs(startNs)));
            }
            selectedCategories = catResult.selectedCategories();
            long catIndexStart = System.nanoTime();
            Map<UUID, WikiIndexPage> merged = new LinkedHashMap<>();
            for (String category : selectedCategories) {
                WikiIndexResult sub = wiki.index(scope, KnowledgeWikiService.MODE_CATEGORY_PAGES, category);
                for (WikiIndexPage page : sub.pages()) {
                    merged.putIfAbsent(page.pageId(), page);
                }
            }
            indexMs += elapsedMs(catIndexStart);
            catalog = new ArrayList<>(merged.values());
            if (catalog.isEmpty()) {
                return new KnowledgeRetrievalSandboxResponse(
                        "OWNER", "NO_MATCH", catalogMode, totalPages, selectedCategories, List.of(),
                        "所选分类下无已发布知识页", List.of(), false, null, "", List.of(),
                        false, null, null, new Timings(indexMs, navigateMs, 0, 0, elapsedMs(startNs)));
            }
        }

        int pageNavBudgetMs = remainingBudgetMs(startNs);
        if (pageNavBudgetMs < MIN_STEP_BUDGET_MS) {
            return degradedTimeout(catalogMode, totalPages, selectedCategories, List.of(), "",
                    List.of(), false, indexMs, navigateMs, 0, 0, startNs);
        }
        long pageNavStart = System.nanoTime();
        KnowledgeSandboxRuntimeClient.NavigateResult navResult;
        try {
            navResult = runtime.navigate(new KnowledgeSandboxRuntimeClient.NavigateRequest(
                    "SELECT_PAGES",
                    question,
                    List.of(),
                    catalog.stream().map(KnowledgeRetrievalSandboxApplicationService::toCatalogPayload).toList()),
                    pageNavBudgetMs);
        } catch (KnowledgeSandboxRuntimeClient.SandboxRuntimeException ex) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", "DEGRADED", catalogMode, totalPages, selectedCategories, List.of(), "",
                    List.of(), false, null, "", List.of(), false, ex.errorCode(), ex.getMessage(),
                    new Timings(indexMs, navigateMs + elapsedMs(pageNavStart), 0, 0, elapsedMs(startNs)));
        }
        navigateMs += elapsedMs(pageNavStart);

        Map<UUID, WikiIndexPage> catalogById = new LinkedHashMap<>();
        for (WikiIndexPage page : catalog) {
            catalogById.put(page.pageId(), page);
        }
        List<UUID> validPageIds = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (UUID pageId : navResult.selectedPageIds()) {
            if (catalogById.containsKey(pageId) && seen.add(pageId)) {
                validPageIds.add(pageId);
            }
        }
        List<CandidatePage> candidates = validPageIds.stream()
                .map(catalogById::get)
                .map(p -> new CandidatePage(p.pageId(), p.title(), p.category(), p.pageType(), p.summary()))
                .toList();

        if (!"MATCHED".equals(navResult.matchStatus()) || validPageIds.isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", "NO_MATCH", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), List.of(), false, null, "", List.of(),
                    false, null, null, new Timings(indexMs, navigateMs, 0, 0, elapsedMs(startNs)));
        }

        long readStart = System.nanoTime();
        WikiPageContentResult readResult = wiki.readPages(scope, validPageIds);
        long readPagesMs = elapsedMs(readStart);
        List<LinkedHintItem> hints = collectHints(readResult.pages());
        if (readResult.pages().isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", "NO_MATCH", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, readResult.truncated(), null, "", List.of(),
                    false, null, "所选候选页当前无可读已发布章节",
                    new Timings(indexMs, navigateMs, readPagesMs, 0, elapsedMs(startNs)));
        }

        int composeBudgetMs = remainingBudgetMs(startNs);
        if (composeBudgetMs < MIN_STEP_BUDGET_MS) {
            return degradedTimeout(catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, readResult.truncated(),
                    indexMs, navigateMs, readPagesMs, 0, startNs);
        }
        long composeStart = System.nanoTime();
        KnowledgeSandboxRuntimeClient.ComposeResult composeResult;
        try {
            composeResult = runtime.compose(new KnowledgeSandboxRuntimeClient.ComposeRequest(
                    question,
                    readResult.pages().stream().map(KnowledgeRetrievalSandboxApplicationService::toReadPagePayload).toList()),
                    composeBudgetMs);
        } catch (KnowledgeSandboxRuntimeClient.SandboxRuntimeException ex) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", "DEGRADED", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, readResult.truncated(), null, "", List.of(),
                    false, ex.errorCode(), ex.getMessage(),
                    new Timings(indexMs, navigateMs, readPagesMs, elapsedMs(composeStart), elapsedMs(startNs)));
        }
        long composeMs = elapsedMs(composeStart);

        List<SourceItem> sources = composeResult.sources().stream()
                .map(s -> new SourceItem(s.reference(), s.title(), s.snippet(), s.versionId(),
                        s.sectionId(), s.anchor(), s.headingPath()))
                .toList();

        if (!"SUFFICIENT".equals(composeResult.evidenceSufficiency()) || sources.isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", "INSUFFICIENT", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, readResult.truncated(), "INSUFFICIENT", "",
                    List.of(), false, null, composeResult.failureReason(),
                    new Timings(indexMs, navigateMs, readPagesMs, composeMs, elapsedMs(startNs)));
        }

        boolean gatePassed = checkEvidenceGateReadOnly(scope, sources);
        String outcome = gatePassed ? "ANSWERED" : "DEGRADED";
        String failureCode = gatePassed ? null : "KNOWLEDGE_EVIDENCE_INVALID";
        String failureMessage = gatePassed ? null : "只读 TOCTOU 证据复核未通过（页面或受众可能刚发生变更）";
        return new KnowledgeRetrievalSandboxResponse(
                "OWNER", outcome, catalogMode, totalPages, selectedCategories, candidates,
                nonNull(navResult.reason()), hints, readResult.truncated(),
                composeResult.evidenceSufficiency(), nonNull(composeResult.content()), sources,
                gatePassed, failureCode, failureMessage,
                new Timings(indexMs, navigateMs, readPagesMs, composeMs, elapsedMs(startNs)));
    }

    private static KnowledgeRetrievalSandboxResponse degradedTimeout(
            String catalogMode, int totalPages, List<String> selectedCategories,
            List<CandidatePage> candidates, String navigationReason,
            List<LinkedHintItem> hints, boolean truncated,
            long indexMs, long navigateMs, long readPagesMs, long composeMs, long startNs) {
        return new KnowledgeRetrievalSandboxResponse(
                "OWNER", "DEGRADED", catalogMode, totalPages, selectedCategories, candidates,
                navigationReason, hints, truncated, null, "", List.of(), false,
                "SANDBOX_TIMEOUT", "检索调试沙盒达到 25 秒总超时预算，已安全降级终止",
                new Timings(indexMs, navigateMs, readPagesMs, composeMs, elapsedMs(startNs)));
    }

    private boolean checkEvidenceGateReadOnly(WikiScope scope, List<SourceItem> sources) {
        List<UUID> sectionIds = sources.stream().map(SourceItem::sectionId).toList();
        if (sectionIds.isEmpty() || sectionIds.stream().anyMatch(Objects::isNull)) {
            return false;
        }
        try {
            wiki.assertEvidenceSections(scope, sectionIds);
            return true;
        } catch (BusinessException ex) {
            log.warn("沙盒只读 TOCTOU 证据复核未通过 communityId={} code={} sectionCount={}",
                    scope.communityId(), ex.getCode(), sectionIds.size(), ex);
            return false;
        }
    }

    private static int remainingBudgetMs(long startNs) {
        long remaining = TOTAL_DEADLINE_MS - elapsedMs(startNs);
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, remaining));
    }

    private static List<LinkedHintItem> collectHints(List<WikiPageContent> pages) {
        List<LinkedHintItem> hints = new ArrayList<>();
        for (WikiPageContent page : pages) {
            for (WikiLinkedHint hint : page.linkedHints()) {
                hints.add(new LinkedHintItem(hint.relation(), page.pageId(),
                        hint.targetPageId(), hint.targetTitle(), hint.summary()));
            }
        }
        return hints;
    }

    private static KnowledgeSandboxRuntimeClient.CategoryPayload toCategoryPayload(WikiCategory c) {
        return new KnowledgeSandboxRuntimeClient.CategoryPayload(c.category(), c.pageCount(), c.sampleTitles());
    }

    private static KnowledgeSandboxRuntimeClient.CatalogPagePayload toCatalogPayload(WikiIndexPage p) {
        return new KnowledgeSandboxRuntimeClient.CatalogPagePayload(p.pageId(), p.title(), p.pageType(),
                p.category(), p.summary(), p.aliases(), p.headings(), p.supersededByPageId());
    }

    private static KnowledgeSandboxRuntimeClient.ReadPagePayload toReadPagePayload(WikiPageContent page) {
        return new KnowledgeSandboxRuntimeClient.ReadPagePayload(
                page.pageId(),
                page.versionId(),
                page.title(),
                page.category(),
                page.sections().stream().map(s -> new KnowledgeSandboxRuntimeClient.SectionPayload(
                        s.sectionId(), s.versionId(), s.articleId(), s.anchor(),
                        s.heading(), s.headingPath(), s.content())).toList(),
                page.linkedHints().stream().map(h -> new KnowledgeSandboxRuntimeClient.LinkedHintPayload(
                        h.relation(), h.targetPageId(), h.targetTitle(), h.summary())).toList());
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static long elapsedMs(long startNs) {
        return Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
    }
}
