package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService.WikiSearchHit;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiCategory;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiIndexPage;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiIndexResult;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiLinkedHint;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiPageContent;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiPageContentResult;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService.WikiSection;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.api.WikiScope.KnowledgeAudience;
import com.propertyagent.server.knowledge.domain.KnowledgeGapRedactor;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.CandidatePage;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.LinkedHintItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.SectionPreviewItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.SourceItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse.Timings;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository;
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
 * ROLE-001 检索调试沙盒编排服务（P018 Phase 2/3，Q6/Q11）。
 *
 * <p>物理零业务副作用：不建会话、不发消息、不建人工工单、不写 {@code knowledge_gap}；
 * 限流通过 PostgreSQL 双域 {@code pg_advisory_xact_lock} 与脱敏审计留痕原子扣减，多实例一致且
 * 不在慢 LLM 调用期间占用数据库连接；支持 {@code OWNER/STAFF/REPAIR/COLLECTION} 生产同构演练，
 * 非 {@code OWNER} 视角强制校验 {@code internal_wiki_outbound_enabled}。</p>
 */
@Service
public class KnowledgeRetrievalSandboxApplicationService {

    static final String AUDIT_ACTION = "KNOWLEDGE_RETRIEVAL_SANDBOX_RUN";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long TOTAL_DEADLINE_MS = 25_000L;
    private static final int INTERNAL_NAV_DEADLINE_MS = 3_000;
    private static final long MIN_STEP_BUDGET_MS = 500L;
    private static final int MAX_SECTION_PREVIEW_CHARS = 500;
    private static final Set<String> ALLOWED_AUDIENCES = Set.of(
            KnowledgeAudience.OWNER, KnowledgeAudience.STAFF,
            KnowledgeAudience.REPAIR, KnowledgeAudience.COLLECTION);
    private static final Set<String> ALLOWED_SIMULATE_ROLES =
            Set.of("ROLE-001", "ROLE-002", "ROLE-003");

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetrievalSandboxApplicationService.class);

    private final KnowledgeWikiService wiki;
    private final KnowledgeSearchService searchService;
    private final KnowledgeOutboundSettingsRepository outboundSettings;
    private final KnowledgeSandboxRuntimeClient runtime;
    private final KnowledgeReadAccessService readAccess;
    private final AuditEventService auditEvents;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final int perMinuteLimit;
    private final int perDayLimit;

    public KnowledgeRetrievalSandboxApplicationService(
            KnowledgeWikiService wiki,
            KnowledgeSearchService searchService,
            KnowledgeOutboundSettingsRepository outboundSettings,
            KnowledgeSandboxRuntimeClient runtime,
            KnowledgeReadAccessService readAccess,
            AuditEventService auditEvents,
            JdbcTemplate jdbc,
            TransactionTemplate transactions,
            @Value("${app.knowledge.sandbox.per-minute-limit:5}") int perMinuteLimit,
            @Value("${app.knowledge.sandbox.per-day-limit:50}") int perDayLimit) {
        this.wiki = wiki;
        this.searchService = searchService;
        this.outboundSettings = outboundSettings;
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
        String audience = resolveAudience(request.audience());
        String simulateRole = resolveSimulateRole(audience, request.simulateRole());

        // P018 Phase 3 Q11：非 OWNER 视角必须先在事务内校验内部 Wiki 外发开关（SET LOCAL GUC 需在事务中生效，防沙盒旁路外发内部知识）。
        if (!KnowledgeAudience.OWNER.equals(audience)) {
            boolean enabled = Boolean.TRUE.equals(transactions.execute(status ->
                    outboundSettings.find(ctx.tenantId(), ctx.communityId())
                            .map(KnowledgeOutboundSettingsRepository.Settings::internalWikiOutboundEnabled)
                            .orElse(false)));
            if (!enabled) {
                throw new BusinessException("EXTERNAL_SEND_DISABLED", HttpStatus.FORBIDDEN,
                        "当前小区未开启内部 Wiki 外发，请先在「外发安全开关」中开启后再调试内部受众检索");
            }
        }

        reserveQuotaAndAudit(ctx, question, audience, simulateRole);
        long startNs = System.nanoTime();
        return switch (audience) {
            case KnowledgeAudience.OWNER -> executeOwnerDryRun(ctx, question, startNs);
            case KnowledgeAudience.STAFF -> executeStaffDryRun(ctx, question, simulateRole, startNs);
            case KnowledgeAudience.REPAIR, KnowledgeAudience.COLLECTION ->
                    executeInternalAgentDryRun(ctx, question, audience, startNs);
            default -> throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "不支持的受众视角: " + audience);
        };
    }

    private static String resolveAudience(String raw) {
        if (raw == null || raw.isBlank()) {
            return KnowledgeAudience.OWNER;
        }
        String normalized = raw.trim().toUpperCase();
        if (!ALLOWED_AUDIENCES.contains(normalized)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "audience 必须为 OWNER/STAFF/REPAIR/COLLECTION");
        }
        return normalized;
    }

    private static String resolveSimulateRole(String audience, String rawRole) {
        if (!KnowledgeAudience.STAFF.equals(audience)) {
            if (rawRole != null && !rawRole.isBlank()) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "simulateRole 仅在 audience=STAFF 时有效");
            }
            return null;
        }
        if (rawRole == null || rawRole.isBlank()) {
            return "ROLE-001";
        }
        String normalized = rawRole.trim().toUpperCase();
        if (!ALLOWED_SIMULATE_ROLES.contains(normalized)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "simulateRole 必须为 ROLE-001/ROLE-002/ROLE-003");
        }
        return normalized;
    }

    /**
     * 通过 PostgreSQL 双域咨询锁串行核验 5 次/分钟、50 次/日限流并同事务落脱敏审计占位，
     * 提交后释放锁与 DB 连接，避免在 LLM HTTP 等待期间持锁。
     */
    private void reserveQuotaAndAudit(
            TenantContext ctx, String question, String audience, String simulateRole) {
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
            context.put("audience", audience);
            if (simulateRole != null) {
                context.put("simulateRole", simulateRole);
            }
            context.put("questionSummary", summary);
            auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                    now, AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                    ctx.operatorId(), null, null, AUDIT_ACTION, "L1", "knowledge_sandbox", ctx.communityId(),
                    null, "STARTED", AuditEventService.RESULT_SUCCESS, null, null, context));
        });
    }

    private KnowledgeRetrievalSandboxResponse executeStaffDryRun(
            TenantContext ctx, String question, String simulateRole, long startNs) {
        WikiScope scope = WikiScope.internalStaff(ctx.tenantId(), ctx.communityId(), Set.of(simulateRole));
        long searchStart = System.nanoTime();
        List<WikiSearchHit> hits = searchService.searchPublishedWiki(scope, question, null, 10);
        long indexMs = elapsedMs(searchStart);
        List<CandidatePage> candidates = hits.stream()
                .map(h -> new CandidatePage(h.articleId(), h.title(), h.category(), h.pageType(), h.snippet()))
                .toList();
        List<SectionPreviewItem> matched = hits.stream()
                .map(h -> new SectionPreviewItem(
                        h.articleId(), h.title(), h.category(), h.pageType(),
                        h.revisionNo(), null, h.sectionAnchor(), h.sectionHeading(), h.snippet()))
                .toList();
        String outcome = hits.isEmpty() ? "NO_MATCH" : "MATCHED";
        String reason = hits.isEmpty()
                ? "在 " + simulateRole + " 可见已发布知识中未检索到匹配条款"
                : "员工助手按 " + simulateRole + " 活角色范围检索命中 " + hits.size() + " 条已发布知识修订版（零模型调用）";
        return new KnowledgeRetrievalSandboxResponse(
                KnowledgeAudience.STAFF, simulateRole, outcome, "STAFF_SEARCH", hits.size(),
                List.of(), candidates, reason, List.of(), matched, false, null, null, List.of(),
                null, null, null, new Timings(indexMs, 0, 0, 0, elapsedMs(startNs)));
    }

    private KnowledgeRetrievalSandboxResponse executeInternalAgentDryRun(
            TenantContext ctx, String question, String audience, long startNs) {
        WikiScope scope = KnowledgeAudience.REPAIR.equals(audience)
                ? WikiScope.repair(ctx.tenantId(), ctx.communityId())
                : WikiScope.collection(ctx.tenantId(), ctx.communityId());

        long indexStart = System.nanoTime();
        WikiIndexResult flat = wiki.index(scope, KnowledgeWikiService.MODE_FLAT, null);
        long indexMs = elapsedMs(indexStart);
        String catalogMode = flat.mode();
        int totalPages = flat.totalPages();

        if (KnowledgeWikiService.MODE_SKIPPED.equals(catalogMode)) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "DEGRADED", catalogMode, 0, List.of(), List.of(),
                    "当前小区内部 Wiki 外发已关闭", List.of(), List.of(), false, null, null, List.of(),
                    null, flat.skippedReason(), "内部 Wiki 外发已关闭",
                    new Timings(indexMs, 0, 0, 0, elapsedMs(startNs)));
        }
        if (KnowledgeWikiService.MODE_BUDGET_EXCEEDED.equals(catalogMode)) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "DEGRADED", catalogMode, totalPages, List.of(), List.of(),
                    "当前受众目录超出单步预算上限，生产环境将静默跳过", List.of(), List.of(), false,
                    null, null, List.of(), null, "BUDGET_EXCEEDED", "单步目录超预算",
                    new Timings(indexMs, 0, 0, 0, elapsedMs(startNs)));
        }
        if (totalPages == 0) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "NO_MATCH", catalogMode, 0, List.of(), List.of(),
                    "当前小区暂无已发布且对 " + audience + " 开放的知识页（生产环境 0 次模型调用直接跳过）",
                    List.of(), List.of(), false, null, null, List.of(), null, null, null,
                    new Timings(indexMs, 0, 0, 0, elapsedMs(startNs)));
        }

        int navBudgetMs = Math.min(INTERNAL_NAV_DEADLINE_MS, remainingBudgetMs(startNs));
        if (navBudgetMs < MIN_STEP_BUDGET_MS) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "DEGRADED", catalogMode, totalPages, List.of(), List.of(),
                    "", List.of(), List.of(), false, null, null, List.of(), null,
                    "SANDBOX_TIMEOUT", "内部受众单步选页达到 3 秒软超时预算",
                    new Timings(indexMs, 0, 0, 0, elapsedMs(startNs)));
        }

        long navStart = System.nanoTime();
        KnowledgeSandboxRuntimeClient.NavigateResult navResult;
        try {
            navResult = runtime.navigate(new KnowledgeSandboxRuntimeClient.NavigateRequest(
                    "SELECT_INTERNAL_PAGES",
                    question,
                    List.of(),
                    flat.pages().stream().map(KnowledgeRetrievalSandboxApplicationService::toCatalogPayload).toList(),
                    audience),
                    navBudgetMs);
        } catch (KnowledgeSandboxRuntimeClient.SandboxRuntimeException ex) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "DEGRADED", catalogMode, totalPages, List.of(), List.of(),
                    "", List.of(), List.of(), false, null, null, List.of(), null,
                    ex.errorCode(), ex.getMessage(),
                    new Timings(indexMs, elapsedMs(navStart), 0, 0, elapsedMs(startNs)));
        }
        long navigateMs = elapsedMs(navStart);

        Map<UUID, WikiIndexPage> catalogById = indexById(flat.pages());
        List<UUID> validPageIds = filterCatalogPageIds(
                navResult.selectedPageIds(), catalogById, KnowledgeWikiServiceImpl.INTERNAL_AGENT_MAX_READ_PAGES);
        List<CandidatePage> candidates = toCandidatePages(validPageIds, catalogById);

        if (!"MATCHED".equals(navResult.matchStatus()) || validPageIds.isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "NO_MATCH", catalogMode, totalPages, List.of(), candidates,
                    nonNull(navResult.reason()), List.of(), List.of(), false, null, null, List.of(),
                    null, null, null, new Timings(indexMs, navigateMs, 0, 0, elapsedMs(startNs)));
        }

        long readStart = System.nanoTime();
        WikiPageContentResult readResult = wiki.readPages(scope, validPageIds);
        long readPagesMs = elapsedMs(readStart);
        if (KnowledgeWikiService.SKIPPED_OUTBOUND_DISABLED.equals(readResult.skippedReason())) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "DEGRADED", KnowledgeWikiService.MODE_SKIPPED, totalPages,
                    List.of(), candidates, "读取章节期间内部 Wiki 外发已关闭", List.of(), List.of(), false,
                    null, null, List.of(), null, KnowledgeWikiService.SKIPPED_OUTBOUND_DISABLED,
                    "内部 Wiki 外发已关闭",
                    new Timings(indexMs, navigateMs, readPagesMs, 0, elapsedMs(startNs)));
        }
        List<LinkedHintItem> hints = collectHints(readResult.pages());
        List<SectionPreviewItem> matchedSections = collectSectionPreviews(readResult.pages(), catalogById);

        if (readResult.pages().isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    audience, null, "NO_MATCH", catalogMode, totalPages, List.of(), candidates,
                    nonNull(navResult.reason()), hints, List.of(), readResult.truncated(),
                    null, null, List.of(), null, null, "所选候选页当前无可读已发布章节",
                    new Timings(indexMs, navigateMs, readPagesMs, 0, elapsedMs(startNs)));
        }

        return new KnowledgeRetrievalSandboxResponse(
                audience, null, "MATCHED", catalogMode, totalPages, List.of(), candidates,
                nonNull(navResult.reason()), hints, matchedSections, readResult.truncated(),
                null, null, List.of(), null, null, null,
                new Timings(indexMs, navigateMs, readPagesMs, 0, elapsedMs(startNs)));
    }

    private KnowledgeRetrievalSandboxResponse executeOwnerDryRun(
            TenantContext ctx, String question, long startNs) {
        WikiScope scope = WikiScope.customerService(ctx.tenantId(), ctx.communityId());
        long indexStart = System.nanoTime();
        WikiIndexResult flat = wiki.index(scope, KnowledgeWikiService.MODE_FLAT, null);
        long indexMs = elapsedMs(indexStart);
        String catalogMode = flat.mode();
        int totalPages = flat.totalPages();

        if (totalPages == 0) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", null, "NO_MATCH", catalogMode, 0, List.of(), List.of(),
                    "当前小区暂无已发布且对业主开放的知识页", List.of(), List.of(), false, null, "", List.of(),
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
                        "OWNER", null, "DEGRADED", catalogMode, totalPages, List.of(), List.of(), "",
                        List.of(), List.of(), false, null, "", List.of(), false, ex.errorCode(), ex.getMessage(),
                        new Timings(indexMs, elapsedMs(catStart), 0, 0, elapsedMs(startNs)));
            }
            navigateMs += elapsedMs(catStart);
            if (!"MATCHED".equals(catResult.matchStatus()) || catResult.selectedCategories().isEmpty()) {
                return new KnowledgeRetrievalSandboxResponse(
                        "OWNER", null, "NO_MATCH", catalogMode, totalPages, List.of(), List.of(),
                        nonNull(catResult.reason()), List.of(), List.of(), false, null, "", List.of(),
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
                        "OWNER", null, "NO_MATCH", catalogMode, totalPages, selectedCategories, List.of(),
                        "所选分类下无已发布知识页", List.of(), List.of(), false, null, "", List.of(),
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
                    "OWNER", null, "DEGRADED", catalogMode, totalPages, selectedCategories, List.of(), "",
                    List.of(), List.of(), false, null, "", List.of(), false, ex.errorCode(), ex.getMessage(),
                    new Timings(indexMs, navigateMs + elapsedMs(pageNavStart), 0, 0, elapsedMs(startNs)));
        }
        navigateMs += elapsedMs(pageNavStart);

        Map<UUID, WikiIndexPage> catalogById = indexById(catalog);
        List<UUID> validPageIds = filterCatalogPageIds(
                navResult.selectedPageIds(), catalogById, Integer.MAX_VALUE);
        List<CandidatePage> candidates = toCandidatePages(validPageIds, catalogById);

        if (!"MATCHED".equals(navResult.matchStatus()) || validPageIds.isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", null, "NO_MATCH", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), List.of(), List.of(), false, null, "", List.of(),
                    false, null, null, new Timings(indexMs, navigateMs, 0, 0, elapsedMs(startNs)));
        }

        long readStart = System.nanoTime();
        WikiPageContentResult readResult = wiki.readPages(scope, validPageIds);
        long readPagesMs = elapsedMs(readStart);
        List<LinkedHintItem> hints = collectHints(readResult.pages());
        if (readResult.pages().isEmpty()) {
            return new KnowledgeRetrievalSandboxResponse(
                    "OWNER", null, "NO_MATCH", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, List.of(), readResult.truncated(), null, "", List.of(),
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
                    "OWNER", null, "DEGRADED", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, List.of(), readResult.truncated(), null, "", List.of(),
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
                    "OWNER", null, "INSUFFICIENT", catalogMode, totalPages, selectedCategories, candidates,
                    nonNull(navResult.reason()), hints, List.of(), readResult.truncated(), "INSUFFICIENT", "",
                    List.of(), false, null, composeResult.failureReason(),
                    new Timings(indexMs, navigateMs, readPagesMs, composeMs, elapsedMs(startNs)));
        }

        boolean gatePassed = checkEvidenceGateReadOnly(scope, sources);
        String outcome = gatePassed ? "ANSWERED" : "DEGRADED";
        String failureCode = gatePassed ? null : "KNOWLEDGE_EVIDENCE_INVALID";
        String failureMessage = gatePassed ? null : "只读 TOCTOU 证据复核未通过（页面或受众可能刚发生变更）";
        return new KnowledgeRetrievalSandboxResponse(
                "OWNER", null, outcome, catalogMode, totalPages, selectedCategories, candidates,
                nonNull(navResult.reason()), hints, List.of(), readResult.truncated(),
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
                "OWNER", null, "DEGRADED", catalogMode, totalPages, selectedCategories, candidates,
                navigationReason, hints, List.of(), truncated, null, "", List.of(), false,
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

    private static Map<UUID, WikiIndexPage> indexById(List<WikiIndexPage> pages) {
        Map<UUID, WikiIndexPage> byId = new LinkedHashMap<>();
        for (WikiIndexPage page : pages) {
            byId.put(page.pageId(), page);
        }
        return byId;
    }

    private static List<UUID> filterCatalogPageIds(
            List<UUID> selectedPageIds, Map<UUID, WikiIndexPage> catalogById, int maxPages) {
        List<UUID> valid = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (UUID pageId : selectedPageIds) {
            if (catalogById.containsKey(pageId) && seen.add(pageId)) {
                valid.add(pageId);
                if (valid.size() >= maxPages) {
                    break;
                }
            }
        }
        return valid;
    }

    private static List<CandidatePage> toCandidatePages(
            List<UUID> pageIds, Map<UUID, WikiIndexPage> catalogById) {
        return pageIds.stream()
                .map(catalogById::get)
                .map(p -> new CandidatePage(p.pageId(), p.title(), p.category(), p.pageType(), p.summary()))
                .toList();
    }

    private static List<SectionPreviewItem> collectSectionPreviews(
            List<WikiPageContent> pages, Map<UUID, WikiIndexPage> catalogById) {
        List<SectionPreviewItem> items = new ArrayList<>();
        for (WikiPageContent page : pages) {
            WikiIndexPage meta = catalogById.get(page.pageId());
            String pageType = meta == null ? null : meta.pageType();
            for (WikiSection section : page.sections()) {
                String content = nonNull(section.content());
                String snippet = truncatePreview(content, MAX_SECTION_PREVIEW_CHARS);
                items.add(new SectionPreviewItem(
                        page.pageId(), page.title(), page.category(), pageType, null,
                        section.sectionId(), section.anchor(), section.heading(), snippet));
            }
        }
        return items;
    }

    private static String truncatePreview(String content, int maxChars) {
        if (content.length() <= maxChars) {
            return content;
        }
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(content.charAt(end - 1))) {
            end--;
        }
        return content.substring(0, end) + "...";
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
