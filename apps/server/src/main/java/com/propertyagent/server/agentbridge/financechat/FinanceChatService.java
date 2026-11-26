package com.propertyagent.server.agentbridge.financechat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.propertyagent.server.agentbridge.modelsetting.AssistantModelService;
import com.propertyagent.server.agentbridge.queryloop.AssistantChatQuota;
import com.propertyagent.server.agentbridge.queryloop.LoopRetryInput;
import com.propertyagent.server.agentbridge.queryloop.LoopToolAuthority;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryHistory;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.*;
import com.propertyagent.server.agentbridge.queryloop.StaffToolCatalog;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class FinanceChatService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(FinanceChatService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String SUMMARY_MODEL = "deepseek-flash";
    private final LoopTurnStore store;
    private final AuditEventService audit;
    private final LoopToolAuthority authority;
    private final StaffToolCatalog catalog;
    private final AssistantModelService models;
    private final StaffQueryLoopClient runtime;
    private final LoopRetryInput retryInput;
    private final JdbcTemplate db;
    private final Clock clock;
    private final AssistantChatQuota quota;
    private final boolean clarifyEnabled;
    private final boolean streamEnabled;
    private final boolean nativeTools;
    private final boolean ambiguityProEnabled;
    private final boolean summaryEnabled;
    private final boolean toolTracePromptEnabled;
    private final ThreadPoolTaskExecutor auditExecutor;
    private final TransactionTemplate admission, update, read, telemetry, streamRead;

    public FinanceChatService(
            LoopTurnStore store,
            AuditEventService audit,
            LoopToolAuthority authority,
            StaffToolCatalog catalog,
            AssistantModelService models,
            StaffQueryLoopClient runtime,
            LoopRetryInput retryInput,
            JdbcTemplate db,
            Clock clock,
            PlatformTransactionManager transactions,
            AssistantChatQuota quota,
            @Value("${P017_CHAT_CLARIFY_ENABLED:false}") boolean clarifyEnabled,
            @Value("${P017_CHAT_STREAM_ENABLED:false}") boolean streamEnabled,
            @Value("${P017_QUERY_LOOP_NATIVE_TOOLS:false}") boolean nativeTools,
            @Value("${P017_CHAT_AMBIGUITY_PRO_ENABLED:false}") boolean ambiguityProEnabled,
            @Value("${P017_CHAT_SUMMARY_ENABLED:false}") boolean summaryEnabled,
            @Value("${P017_CHAT_TOOL_TRACE_PROMPT:false}") boolean toolTracePromptEnabled) {
        this.store = store;
        this.audit = audit;
        this.authority = authority;
        this.catalog = catalog;
        this.models = models;
        this.runtime = runtime;
        this.retryInput = retryInput;
        this.db = db;
        this.clock = clock;
        this.quota = quota;
        this.clarifyEnabled = clarifyEnabled;
        this.streamEnabled = streamEnabled;
        this.nativeTools = nativeTools;
        this.ambiguityProEnabled = ambiguityProEnabled;
        this.summaryEnabled = summaryEnabled;
        this.toolTracePromptEnabled = toolTracePromptEnabled;
        auditExecutor = new ThreadPoolTaskExecutor();
        auditExecutor.setCorePoolSize(1);
        auditExecutor.setMaxPoolSize(2);
        auditExecutor.setQueueCapacity(128);
        auditExecutor.setThreadNamePrefix("staff-chat-audit-");
        auditExecutor.initialize();
        admission = new TransactionTemplate(transactions);
        admission.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        update = new TransactionTemplate(transactions);
        read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        streamRead = new TransactionTemplate(transactions);
        streamRead.setReadOnly(true);
        streamRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        telemetry = new TransactionTemplate(transactions);
        telemetry.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        telemetry.setTimeout(3);
    }

    @jakarta.annotation.PreDestroy
    void stopAuditExecutor() {
        auditExecutor.shutdown();
    }

    public record Context(
            String sessionContext,
            boolean canQuery,
            boolean enabled,
            boolean loopEnabled,
            boolean canStartLoop,
            List<String> availableTools,
            boolean catalogAvailable,
            boolean conversationEnabled,
            boolean historyEnabled,
            boolean historyEgressEnabled,
            boolean streamEnabled,
            boolean summaryEnabled,
            boolean toolTracePromptEnabled,
            boolean turnInsightsEnabled,
            String roleScopeRevision) {}

    public record Receipt(UUID turnId) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Feedback(boolean helpful, String reason) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Trace(
            UUID turnId, String modelId, int modelCalls, List<ModelCall> calls, List<Step> steps, Feedback feedback) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryItems<T>(List<T> items, String nextCursor) {}

    public record RecentConversation(UUID conversationId, Instant lastAt, String title) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SavedTurn(UUID turnId, Instant createdAt, String status, String question, String answer) {}

    public record Filters(
            String period, String feeType, LocalDate asOfDate, Integer minArrearsDays) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record View(
            UUID turnId,
            String status,
            boolean canRetry,
            Filters filters,
            StaffUnpaidQuery.Result result,
            String message,
            String engine,
            List<Step> steps,
            int modelCalls,
            String answer,
            String failureCode,
            UUID conversationId,
            String displayQuestion,
            String displayContent,
            Boolean displayAvailable,
            Clarification clarification,
            ActiveTool activeTool) {}

    record StreamFrame(View view, long revision, boolean active) {}

    private record Admission(View response, Launch launch) {}

    private static final class ConcurrentReceipt extends RuntimeException {}

    public Context context(TenantContext scope, String token) {
        return read.execute(
                tx -> {
                    var roles = authority.roles(scope);
                    boolean old = authority.legacyEnabled(scope),
                            loop = authority.loopEnabled(scope);
                    var queryRoles = authority.queryRoles(roles);
                    boolean eligible = loop && catalog.available() && !queryRoles.isEmpty();
                    return new Context(
                            token,
                            old && finance(roles),
                            old,
                            loop,
                            eligible,
                            eligible ? catalog.toolIds(queryRoles) : List.of(),
                            catalog.available(),
                            eligible && authority.conversationEnabled(scope),
                            eligible && authority.historyEnabled(scope),
                            eligible && authority.historyEgressEnabled(scope),
                            eligible && streamEnabled,
                            eligible && authority.historyEgressEnabled(scope) && summaryEnabled,
                            eligible && authority.historyEgressEnabled(scope) && toolTracePromptEnabled,
                            eligible && authority.historyEnabled(scope),
                            roleScopeRevision(roles));
                });
    }

    private static String roleScopeRevision(List<String> roles) {
        String canonical = "p017-roles-v1\n" + String.join("\n", roles.stream().distinct().sorted().toList());
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public Receipt receipt(TenantContext s, UUID key) {
        return read.execute(
                tx -> {
                    var roles = authority.roles(s);
                    authority.requireLegacy(s);
                    var row = store.byKey(s, key);
                    if (row == null) throw LoopTurnStore.missing();
                    permission(s, roles, row);
                    return new Receipt(row.id());
                });
    }

    public HistoryItems<RecentConversation> recentConversations(TenantContext scope) {
        return recentConversations(scope, null, null);
    }

    public HistoryItems<RecentConversation> recentConversations(TenantContext scope, Integer limit, String cursor) {
        return read.execute(tx -> {
            var roles = historyRoles(scope);
            var page = FinanceChatPage.from(limit, cursor, FinanceChatPage.LIST);
            var items = store.recentConversations(scope, roles, catalog.readableDigests(), page);
            if (items.size() <= page.limit()) return new HistoryItems<>(items, null);
            var edge = items.get(page.limit() - 1);
            String next = new FinanceChatPage.Boundary(edge.lastAt(), edge.conversationId())
                    .encode(FinanceChatPage.LIST);
            return new HistoryItems<>(List.copyOf(items.subList(0, page.limit())), next);
        });
    }

    public HistoryItems<SavedTurn> recentTurns(TenantContext scope, UUID conversationId) {
        return recentTurns(scope, conversationId, null, null);
    }

    public HistoryItems<SavedTurn> recentTurns(
            TenantContext scope, UUID conversationId, Integer limit, String cursor) {
        return read.execute(tx -> {
            var roles = historyRoles(scope);
            if (!StaffQueryHistory.anchorReadable(db, scope, conversationId, roles, catalog.readableDigests())
                    || !store.managed(scope, conversationId)) throw LoopTurnStore.missing();
            var page = FinanceChatPage.from(limit, cursor, conversationId);
            var items = store.recentTurns(scope, roles, catalog.readableDigests(), conversationId, page);
            if (items.isEmpty() && cursor == null) throw LoopTurnStore.missing();
            String next = null;
            if (items.size() > page.limit()) {
                var edge = items.get(page.limit() - 1);
                next = new FinanceChatPage.Boundary(edge.createdAt(), edge.turnId()).encode(conversationId);
                items = items.subList(0, page.limit());
            }
            var chronological = new ArrayList<>(items);
            java.util.Collections.reverse(chronological);
            return new HistoryItems<>(List.copyOf(chronological), next);
        });
    }

    public void renameConversation(TenantContext scope, UUID id, String title) {
        update.executeWithoutResult(tx -> {
            var roles = historyRoles(scope);
            permission(scope, roles, store.conversation(scope, id, true));
            if (!store.rename(scope, id, title)) throw LoopTurnStore.missing();
        });
    }

    public void deleteConversation(TenantContext scope, UUID id) {
        update.executeWithoutResult(tx -> {
            var roles = historyRoles(scope);
            permission(scope, roles, store.conversation(scope, id, true));
            UUID active = store.activeTurn(scope, id);
            if (active != null) throw new ConversationBusy(active);
            if (!store.deleteConversation(scope, id)) throw LoopTurnStore.missing();
        });
    }

    public void feedback(TenantContext scope, UUID id, Feedback feedback) {
        update.executeWithoutResult(tx -> {
            if (!authority.historyEnabled(scope)) throw LoopToolAuthority.denied();
            var turn = owned(scope, id, false);
            if (!turn.loop()) throw LoopTurnStore.missing();
            if (turn.conversation() != null) store.conversation(scope, turn.conversation(), true);
            var locked = owned(scope, id, true);
            if (locked.active()) throw conflict("查询结束后可以反馈");
            store.saveFeedback(locked, promptVersion(locked), feedback);
        });
    }

    public Trace trace(TenantContext scope, UUID id) {
        return read.execute(tx -> {
            if (!authority.historyEnabled(scope)) throw LoopToolAuthority.denied();
            var turn = owned(scope, id, false);
            if (!turn.loop() || turn.active()) throw LoopTurnStore.missing();
            return new Trace(id, turn.modelId(), turn.modelCalls(), store.modelCalls(id), store.steps(id),
                    store.feedback(id));
        });
    }

    private List<String> historyRoles(TenantContext scope) {
        authority.requireLoop(scope);
        if (!authority.historyEnabled(scope)) throw LoopToolAuthority.denied();
        if (!catalog.available()) throw unavailable();
        var roles = authority.roles(scope).stream().filter(catalog::hasTools).toList();
        if (roles.isEmpty()) throw LoopToolAuthority.denied();
        return roles;
    }

    /**
     * Existing T02 joins this caller's business snapshot. It never polls Runtime or reruns a tool.
     */
    public View readSource(TenantContext scope, UUID id) {
        return read.execute(tx -> metadata(owned(scope, id, false)));
    }

    public View submit(TenantContext scope, UUID key, FinanceChatCommand command) {
        Admission accepted;
        try {
            accepted =
                    LoopToolAuthority.readWithSerializationRetry(
                            admission, () -> reserve(scope, key, command), 12);
        } catch (ConcurrentReceipt collision) {
            return read.execute(
                    tx -> {
                        var roles = authority.roles(scope);
                        authority.requireLegacy(scope);
                        var row = store.byKey(scope, key);
                        if (row == null) {
                            if (command.conversation() != null) {
                                permission(
                                        scope,
                                        roles,
                                        store.conversation(scope, command.conversation(), false));
                                checkAvailable(scope, command.conversation(), command);
                            }
                            throw conflict("请重新核对原请求回执");
                        }
                        permission(scope, roles, row);
                        return replay(row, command);
                    });
        }
        if (accepted.launch() == null) return accepted.response();
        // The turn, its immutable model/version and idempotency claim committed before any remote
        // work.
        var launch = accepted.launch();
        String fingerprint;
        try {
            fingerprint = launch.nativeTools()
                    ? runtime.profile(launch.modelId(), true) : runtime.profile(launch.modelId());
        } catch (RemoteFailure error) {
            return rejectLaunch(scope, launch.turnId(), error.code());
        }
        if (launch.deploymentFingerprint() != null
                && !launch.deploymentFingerprint().equals(fingerprint))
            return rejectLaunch(scope, launch.turnId(), "DEPLOYMENT_CHANGED");
        var prepared = bindSummaryDeployment(launch.pinned(fingerprint));
        var historyOptions = prepared.historyOptions();
        String summaryDeployment = historyOptions == null || !historyOptions.generatesSummary() ? null
                : SUMMARY_MODEL.equals(prepared.modelId()) ? fingerprint : historyOptions.summaryDeploymentFingerprint();
        Boolean pinned =
                update.execute(
                        tx -> {
                            var row = owned(scope, launch.turnId(), true);
                            return row.active()
                                    && !row.overdue()
                                    && row.nativeTools() == launch.nativeTools()
                                    && store.pin(row.id(), fingerprint, summaryDeployment);
                        });
        if (!Boolean.TRUE.equals(pinned)) return readSource(scope, launch.turnId());
        try {
            runtime.start(prepared);
        } catch (RemoteFailure failure) {
            // Unknown transport outcome is never a new task or a second POST. Poll the admitted ID.
            if (!failure.definite()) {
                var current = readSource(scope, launch.turnId());
                if ("CANCELLED".equals(current.status())) notifyStop(launch.turnId());
                return current;
            }
            return rejectLaunch(scope, launch.turnId(), failure.code());
        }
        var current = update.execute(
                tx -> {
                    var row = owned(scope, launch.turnId(), true);
                    if (row.active()) store.setRunning(row.id());
                    return metadata(store.byId(scope, row.id(), false));
                });
        if ("CANCELLED".equals(current.status())) notifyStop(launch.turnId());
        return current;
    }

    private Launch bindSummaryDeployment(Launch launch) {
        var options = launch.historyOptions();
        if (options == null || !options.generatesSummary() || SUMMARY_MODEL.equals(launch.modelId()))
            return launch;
        try {
            String deployment = runtime.profile(SUMMARY_MODEL);
            if (deployment != null)
                return launch.withHistoryOptions(new HistoryOptions(true, List.of(),
                        launch.modelConfigRevision(), deployment, options.toolTraceHints()));
        } catch (RemoteFailure unavailable) {
            LOG.warn("staff_query_loop_summary_profile_unavailable");
        }
        // Keep the Runtime's short history fallback even without an auxiliary model binding.
        return launch;
    }

    private Admission reserve(TenantContext scope, UUID key, FinanceChatCommand c) {
        List<String> roles = authority.roles(scope);
        authority.requireLegacy(scope);
        var previous = store.byKey(scope, key);
        if (previous != null) {
            permission(scope, roles, previous);
            return new Admission(replay(previous, c), null);
        }
        authority.requireLoop(scope);
        var origin = c.source() == null ? null : store.byId(scope, c.source(), false);
        if (origin != null) permission(scope, roles, origin);
        if (!catalog.available()) throw unavailable();
        var queryRoles = authority.queryRoles(roles);
        String role = queryRoles.isEmpty() ? null : queryRoles.get(0);
        if (role == null) throw LoopToolAuthority.denied();
        String lastToolId = lastTool(origin);
        String question = c.question();
        LocalDate asOf = LocalDate.now(clock.withZone(SHANGHAI));
        Filters source = origin == null ? null : origin.filters();
        UUID id = UUID.randomUUID();
        boolean retry = "RETRY".equals(c.mode());
        UUID conversation = conversation(scope, roles, c, origin, id, retry);
        boolean demo = conversation != null;
        boolean pinRetry = false;
        String displayQuestion = c.question();
        if ("RETRY".equals(c.mode())) {
            if (origin == null || !origin.canRetry()) throw conflict("原轮不可重试，请重新提问");
            if (origin.loop()) {
                question = retryInput.open(store.retryBytes(origin.id()), scope, origin.id());
                // Reproduce the effective statistics day and source behind the original question.
                pinRetry = origin.failedFilters() != null || origin.pinnedRetry();
                source = origin.failedFilters() == null ? origin.source() : origin.failedFilters();
                asOf = origin.asOf();
            } else {
                question = "按原账期重新查询未缴物业费人数，沿用原统计日和逾期天数条件。";
                asOf = source.asOfDate();
                pinRetry = true;
            }
            displayQuestion = "按原问题重试";
        } else if (c.clarificationAnswer() != null) {
            if (!"CLARIFY".equals(origin.status())) throw invalidClarification();
            asOf = origin.asOf();
            if ("minArrearsDays".equals(origin.clarificationField())) {
                String days = c.clarificationAnswer().strip().replaceFirst("\\s*天$", "");
                if (!Clarification.validOverdueOption(days)) throw FinanceChatCommand.invalid();
                var period = origin.clarificationPeriod();
                if (period == null && origin.filters() != null)
                    period = java.time.YearMonth.parse(origin.filters().period()).atDay(1);
                question = "查" + (period == null ? "" : java.time.YearMonth.from(period) + "的")
                        + "至少逾期" + days + "天的未缴物业费";
                if (origin.unpaidStep() != null)
                    question += "，如果有未缴，再查这些账单的催缴任务";
                displayQuestion = days + "天";
            } else {
                var month = canonicalMonth(c.clarificationAnswer(), asOf.getYear());
                var days = origin.clarificationDays();
                question = "查" + month + "的" + (days == null ? "" : "至少逾期" + days + "天的")
                        + "未缴物业费";
                displayQuestion = month;
            }
            source = null;
        } else if (origin != null && !"SUCCEEDED".equals(origin.status()))
            throw conflict("请选择已成功的查询作为来源");
        boolean longHistory = demo && !c.start() && summaryEnabled && authority.historyEgressEnabled(scope)
                && store.summaryEligible(scope, conversation, roles, catalog.digest());
        var cached = longHistory ? validatedSummary(scope, conversation, roles) : null;
        var history = demo ? history(scope, roles, conversation, c, origin, question, retry, longHistory, cached) : null;
        if (demo && !pinRetry) source = null;
        if (demo && !c.start()) quota.requireToolRoom(scope, conversation);
        boolean preferPro = demo && clarifyEnabled && ambiguityProEnabled && !retry
                && c.clarificationAnswer() == null && authority.historyEgressEnabled(scope)
                && difficultChoice(question, asOf);
        var model = models.bindQueryLoop(scope, preferPro, nativeTools);
        var options = historyOptions(scope, conversation, roles, queryRoles, history, longHistory, cached);
        byte[] protectedInput = retryInput.seal(question, scope, id);
        quota.admitTurn(scope, id);
        if (!store.reserve(
                    id,
                    scope,
                    key,
                    c,
                    model,
                    role,
                    queryRoles,
                    catalog.digest(),
                    asOf,
                    source,
                    pinRetry,
                    protectedInput,
                    conversation,
                    history == null ? null : history.id(),
                    history != null && history.fixed(),
                    demo && authority.historyEnabled(scope) ? displayQuestion : null,
                    demo ? explicitClarificationPeriod(question, asOf) : null,
                    demo ? explicitClarificationDays(question) : null,
                    nativeTools))
            throw new ConcurrentReceipt();
        if (history != null) {
            store.rememberHistoryContext(id, history.sourceIds(), history.context().digest(),
                    options == null ? null : StaffQueryHistory.traceDigest(options.toolTraceHints()));
        }
        return new Admission(
                null,
                new Launch(
                        id,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        role,
                        queryRoles,
                        lastToolId,
                        question,
                        model.modelId(),
                        model.revision(),
                        model.deployment(),
                        catalog.version(),
                        catalog.digest(),
                        source,
                        asOf,
                        demo && clarifyEnabled,
                        demo,
                        history == null ? null : history.context(),
                        nativeTools,
                        options));
    }

    private String lastTool(LoopTurnStore.Row origin) {
        if (origin == null || !origin.loop()) return null;
        String last = null;
        for (Step step : store.steps(origin.id())) {
            if ("OK".equals(step.status())) last = step.toolId();
        }
        return last;
    }

    private UUID conversation(
            TenantContext scope,
            List<String> roles,
            FinanceChatCommand c,
            LoopTurnStore.Row origin,
            UUID id,
            boolean retry) {
        UUID conversation = c.start() ? id : c.conversation();
        if (retry && origin != null) conversation = origin.conversation();
        boolean demo = conversation != null;
        if (demo && !authority.conversationEnabled(scope)) throw LoopToolAuthority.denied();
        if (!retry && origin != null && !Objects.equals(conversation, origin.conversation()))
            throw LoopTurnStore.missing();
        if (demo && !c.start()) {
            var anchor = store.conversation(scope, conversation, true);
            permission(scope, roles, anchor);
            checkAvailable(scope, conversation, c);
        }
        return conversation;
    }

    private record History(UUID id, boolean fixed, ConversationContext context, List<UUID> sourceIds) {}

    private HistoryOptions historyOptions(
            TenantContext scope, UUID conversation, List<String> roles, List<String> queryRoles, History history,
            boolean useSummary, LoopTurnStore.SavedSummary cached) {
        if (history == null || !authority.historyEgressEnabled(scope)) return null;
        var hints = toolTracePromptEnabled
                ? StaffQueryHistory.traceHints(db, scope, conversation, roles, catalog, queryRoles, history.sourceIds())
                : List.<TraceHint>of();
        if (hints.isEmpty() && !useSummary) return null;
        List<Integer> reuse = reusableSummary(history, cached);
        return new HistoryOptions(useSummary, reuse, null, null, hints);
    }

    private LoopTurnStore.SavedSummary validatedSummary(TenantContext scope, UUID conversation, List<String> roles) {
        var saved = store.summary(scope, conversation);
        if (saved == null) return null;
        var verified = StaffQueryHistory.bound(db, scope, conversation, roles, catalog.digest(),
                null, false, saved.ids(), saved.digest());
        if (verified == null) return null;
        try {
            var persisted = SummaryJson.MAPPER.readTree(saved.json());
            return persisted.equals(verified.context().json().get("recentTurns")) ? saved : null;
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            return null;
        }
    }

    private static List<Integer> reusableSummary(History history, LoopTurnStore.SavedSummary saved) {
        if (saved == null) return List.of();
        var indexes = saved.ids().stream().map(history.sourceIds()::indexOf).toList();
        return indexes.stream().anyMatch(i -> i < 0) ? List.of()
                : retainOlderIndexes(indexes, history.sourceIds().size());
    }

    private static List<Integer> retainOlderIndexes(List<Integer> indexes, int windowSize) {
        var older = indexes.stream().filter(i -> i < windowSize - 2).toList();
        return (older.isEmpty() ? indexes.stream() : older.stream()).sorted().toList();
    }

    private static final class SummaryJson {
        private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
                new com.fasterxml.jackson.databind.ObjectMapper();
    }

    private static ConversationContext summarySubset(ConversationContext context, List<Integer> indexes) {
        var turns = indexes.stream().map(i -> context.recentTurns().get(i).filtersOnly()).toList();
        return new ConversationContext(turns);
    }

    private History history(
            TenantContext scope,
            List<String> roles,
            UUID conversation,
            FinanceChatCommand c,
            LoopTurnStore.Row origin,
            String question,
            boolean retry,
            boolean longHistory,
            LoopTurnStore.SavedSummary cached) {
        if (c.clarificationAnswer() != null) return null;
        var reference =
                retry
                        ? (origin.historySource() == null
                                ? Reference.NONE
                                : origin.fixed() ? Reference.BILLS : Reference.FILTERS)
                        : reference(question);
        if (reference == Reference.NONE) {
            if (!authority.historyEgressEnabled(scope)) return null;
            var window = historyWindow(scope, conversation, roles, null, false, longHistory, cached);
            return window == null ? null : new History(null, false, window.context(), window.ids());
        }
        if (origin == null) {
            if (reference == Reference.BILLS) throw selectionUnavailable();
            return null;
        }
        if (!authority.historyEgressEnabled(scope))
            throw new BusinessException(
                    "FORBIDDEN", HttpStatus.FORBIDDEN, "当前小区未授权发送对话历史，请在本轮重新说明查询条件");
        var selected = origin;
        if (retry
                || (origin.unpaidStep() == null
                        && origin.fixed()
                        && origin.historySource() != null)) {
            // A successful task lookup does not own a new unpaid selection. Its authorized
            // original bill-query locator is canonical; never scan for an alternative turn.
            if (!retry
                    && store.steps(origin.id()).stream()
                            .noneMatch(
                                    step ->
                                            StaffToolCatalog.TASKS.equals(step.toolId())
                                                    && "OK".equals(step.status())))
                throw selectionUnavailable();
            selected = owned(scope, origin.historySource(), false);
        }
        if (!conversation.equals(selected.conversation()) || !"SUCCEEDED".equals(selected.status()))
            throw LoopTurnStore.missing();
        boolean fixed = reference == Reference.BILLS;
        var f = selected.filters();
        if (f == null || selected.unpaidStep() == null) throw selectionUnavailable();
        var trace = store.steps(selected.id());
        int step = selected.unpaidStep() - 1;
        if (step >= trace.size()
                || !StaffToolCatalog.UNPAID.equals(trace.get(step).toolId())
                || !"OK".equals(trace.get(step).status())) throw selectionUnavailable();
        var projection = store.projection(selected.id(), f);
        if (projection == null || (fixed && projection.billNos() == null))
            throw selectionUnavailable();
        var window = historyWindow(scope, conversation, roles, selected.id(), fixed, longHistory, cached);
        if (window == null) throw selectionUnavailable();
        return new History(selected.id(), fixed, window.context(), window.ids());
    }

    private StaffQueryHistory.Window historyWindow(
            TenantContext scope, UUID conversation, List<String> roles, UUID selected, boolean fixed,
            boolean longHistory, LoopTurnStore.SavedSummary cached) {
        return longHistory
                ? StaffQueryHistory.longWindow(db, scope, conversation, roles, catalog.digest(), selected, fixed,
                        cached == null ? List.of() : cached.ids())
                : StaffQueryHistory.latest(db, scope, conversation, roles, catalog.digest(), selected, fixed);
    }

    private void checkAvailable(
            TenantContext scope, UUID conversation, FinanceChatCommand command) {
        if (command.clarificationAnswer() != null && store.answered(command.source()))
            throw invalidClarification();
        UUID active = store.activeTurn(scope, conversation);
        if (active != null) throw new ConversationBusy(active);
    }

    static final class ConversationBusy extends BusinessException {
        final UUID turnId;

        ConversationBusy(UUID turnId) {
            super("CONVERSATION_BUSY", HttpStatus.CONFLICT, "该对话已有查询进行中");
            this.turnId = turnId;
        }
    }

    private static BusinessException selectionUnavailable() {
        return new BusinessException(
                "BILL_SELECTION_UNAVAILABLE",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "无法完整定位原查询的账单，请重新查询或缩小范围");
    }

    private static BusinessException invalidClarification() {
        return new BusinessException("CLARIFY_SOURCE_INVALID", HttpStatus.CONFLICT, "该澄清已回答或来源无效");
    }

    private enum Reference {
        NONE,
        FILTERS,
        BILLS
    }

    private static final java.util.regex.Pattern PRIOR =
            java.util.regex.Pattern.compile(
                    "(?:这|那)(?:些|批|几|[一二两三四五六七八九十0-9]+)[张笔份个]?|刚才|上(?:次|轮)|上述|上面");
    private static final java.util.regex.Pattern PERIOD =
            java.util.regex.Pattern.compile(
                    "[1-9][0-9]{3}-(0[1-9]|1[0-2])(?![0-9])|(?:[0-9一二三四五六七八九十]+|上个?|这个?|本|当|下个?)\\h*月");
    private static final java.util.regex.Pattern UNPAID =
            java.util.regex.Pattern.compile("未[缴交付]|欠[费缴]|拖欠|没[有交缴]*[交缴]|还欠");

    private static Reference reference(String question) {
        boolean prior = PRIOR.matcher(question).find();
        boolean unpaid = UNPAID.matcher(question).find();
        boolean current = unpaid && question.matches("(?s).*(现在|当前|目前|最新).*");
        boolean combined = unpaid && question.matches("(?s).*(再|然后|顺便|并|同时|以及|有的话|如有).{0,18}催缴.*");
        if (prior && question.contains("催缴") && !combined && !question.contains("现在还欠"))
            return Reference.BILLS;
        if (!PERIOD.matcher(question).find() && unpaid && (prior || current))
            return Reference.FILTERS;
        return Reference.NONE;
    }

    private static final String MONTH_NUMBER = "(?:0?[1-9]|1[0-2]|十[一二]?|[一二三四五六七八九])";

    private static String canonicalMonth(String raw, int year) {
        String value = raw.strip();
        var matcher =
                java.util.regex.Pattern.compile(
                                "(?:([1-9][0-9]{3})(?:-|\\h*年\\h*))?(" + MONTH_NUMBER + ")(?:\\h*月)?")
                        .matcher(value);
        if (!matcher.matches()) throw FinanceChatCommand.invalid();
        String token = matcher.group(2);
        int month = switch (token) {
            case "十" -> 10;
            case "十一" -> 11;
            case "十二" -> 12;
            default -> Character.isDigit(token.charAt(0))
                    ? Integer.parseInt(token) : "一二三四五六七八九".indexOf(token) + 1;
        };
        return java.time.YearMonth.of(
                        matcher.group(1) == null ? year : Integer.parseInt(matcher.group(1)),
                        month)
                .toString();
    }

    private static final java.util.regex.Pattern CLARIFY_MONTH = java.util.regex.Pattern.compile(
            "(?<![0-9])(?:[1-9][0-9]{3}-(?:0[1-9]|1[0-2])(?![0-9-])"
                    + "|(?:[1-9][0-9]{3}\\h*年\\h*)?" + MONTH_NUMBER + "\\h*月)"
                    + "|(?:上个?|下个?|这个?|本|当)\\h*月");
    private static final java.util.regex.Pattern CLARIFY_DAYS = java.util.regex.Pattern.compile(
            "逾期\\s*(至少|满|超过|大于|不低于|不少于)?\\s*([0-9]{1,4})\\s*天(?!内|以内|以下)");
    private static final java.util.regex.Pattern THRESHOLD_CHOICE =
            java.util.regex.Pattern.compile("逾期[^0-9。；]{0,12}([1-9][0-9]{0,3})\\s*天[^。；]{0,8}"
                    + "(?:还是|或者)[^0-9。；]{0,12}([1-9][0-9]{0,3})\\s*天");

    private static boolean difficultChoice(String question, LocalDate asOf) {
        if (!UNPAID.matcher(question).find()) return false;
        var threshold = THRESHOLD_CHOICE.matcher(question);
        if (threshold.find() && Clarification.validOverdueOption(threshold.group(1))
                && Clarification.validOverdueOption(threshold.group(2))
                && !threshold.group(1).equals(threshold.group(2))) return true;
        for (String separator : List.of("还是", "或者")) {
            int at = question.indexOf(separator);
            if (at < 0) continue;
            var left = explicitClarificationPeriod(question.substring(0, at), asOf);
            var right = explicitClarificationPeriod(question.substring(at + separator.length()), asOf);
            if (left != null && right != null && !left.equals(right)) return true;
        }
        return false;
    }

    private static LocalDate explicitClarificationPeriod(String question, LocalDate asOf) {
        var match = CLARIFY_MONTH.matcher(question);
        LocalDate resolved = null;
        while (match.find()) {
            var token = match.group();
            var value = java.time.YearMonth.from(asOf);
            if (token.startsWith("上")) value = value.minusMonths(1);
            else if (token.startsWith("下")) value = value.plusMonths(1);
            else if (!token.matches("(?:这个?|本|当)\\h*月"))
                value = java.time.YearMonth.parse(canonicalMonth(token, asOf.getYear()));
            if (resolved != null && !resolved.equals(value.atDay(1))) return null;
            resolved = value.atDay(1);
        }
        return resolved;
    }

    private static Integer explicitClarificationDays(String question) {
        var match = CLARIFY_DAYS.matcher(question);
        if (!match.find()) return null;
        int value = Integer.parseInt(match.group(2));
        if ("超过".equals(match.group(1)) || "大于".equals(match.group(1))) value++;
        return value <= 3650 && !match.find() ? value : null;
    }

    private View rejectLaunch(TenantContext s, UUID id, String code) {
        var view =
                update.execute(
                        tx -> {
                            var row = owned(s, id, true);
                            if (row.active())
                                terminate(
                                        s,
                                        row,
                                        "FAILED",
                                        safeCode(code),
                                        store.steps(id).size(),
                                        row.modelCalls());
                            return metadata(store.byId(s, id, false));
                        });
        if ("DEPLOYMENT_CHANGED".equals(code) && !"CANCELLED".equals(view.status()))
            throw new BusinessException(code, HttpStatus.CONFLICT, "部署已变更，请在模型设置中重新验证");
        return view;
    }

    public View read(TenantContext s, UUID id) {
        var old = read.execute(tx -> owned(s, id, false));
        if (!old.loop()
                || "FAILED".equals(old.status())
                || "CANCELLED".equals(old.status())
                || (old.conversation() != null && !old.active()))
            return read.execute(tx -> metadata(owned(s, id, false)));
        Progress progress;
        try {
            progress = runtime.poll(id);
        } catch (RemoteFailure e) {
            return old.active() && old.overdue() ? timedOut(s, id) : readSource(s, id);
        }
        if (progress == null)
            return old.active() && old.overdue() ? timedOut(s, id) : readSource(s, id);
        var accepted = new java.util.concurrent.atomic.AtomicBoolean();
        var answer = update.execute(tx -> ingest(s, id, progress, accepted));
        if (accepted.get() && !progress.modelCallRecords().isEmpty()) {
            enqueueModelAudit(s, id, progress.modelCallRecords());
        }
        if (accepted.get() && progress.verifiedProgress() && !progress.summarySourceIndexes().isEmpty()
                && ("SUCCEEDED".equals(answer.status()) || "CLARIFY".equals(answer.status())))
            enqueueSummary(s, id, progress.summarySourceIndexes());
        if (accepted.get() && !"RUNNING".equals(progress.status())
                && progress.modelCalls() > progress.modelCallRecords().size()) {
            LOG.warn("staff_query_loop_model_audit_partial turn={} logical={} records={}",
                    id, progress.modelCalls(), progress.modelCallRecords().size());
        }
        if (answer.answer() != null || answer.result() != null)
            read.executeWithoutResult(tx -> owned(s, id, false));
        return answer;
    }

    private void requireStream() {
        if (!streamEnabled)
            throw new BusinessException("CHAT_STREAM_DISABLED", HttpStatus.FORBIDDEN, "当前环境未启用实时查询进度");
    }

    StreamFrame streamFrame(TenantContext scope, UUID id, boolean poll) {
        requireStream();
        View observed = poll ? read(scope, id) : null;
        return streamRead.execute(tx -> {
            var row = owned(scope, id, false);
            if (!row.loop()) throw LoopTurnStore.missing();
            var saved = metadata(row);
            var view = observed != null && saved.status().equals(observed.status())
                    && saved.steps().equals(observed.steps()) && saved.modelCalls() == observed.modelCalls()
                    && Objects.equals(saved.activeTool(), observed.activeTool())
                    && Objects.equals(saved.displayQuestion(), observed.displayQuestion())
                    && Objects.equals(saved.displayContent(), observed.displayContent()) ? observed : saved;
            return new StreamFrame(view, row.streamRevision(), row.active());
        });
    }

    private record Stopped(View view, boolean changed, List<ModelCall> modelCalls) {}

    public View stop(TenantContext scope, UUID id) {
        var admitted = streamFrame(scope, id, false);
        if (!admitted.active()) return admitted.view();
        Progress beforeStop = sampleBeforeStop(id);
        var outcome = update.execute(tx -> {
            var row = owned(scope, id, true);
            if (!row.active()) return new Stopped(metadata(row), false, List.of());
            var previous = store.steps(id);
            var sampled = beforeStop == null ? null : validatedSteps(row, beforeStop);
            boolean acceptSample = sampled != null && beforeStop.modelCalls() >= row.modelCalls()
                    && sampled.size() >= previous.size() && sampled.subList(0, previous.size()).equals(previous);
            if (acceptSample)
                for (var step : sampled.subList(previous.size(), sampled.size())) store.append(scope, id, step);
            terminate(scope, row, "CANCELLED", null,
                    acceptSample ? sampled.size() : previous.size(),
                    acceptSample ? beforeStop.modelCalls() : row.modelCalls());
            return new Stopped(metadata(store.byId(scope, id, false)), true,
                    acceptSample ? beforeStop.modelCallRecords() : List.of());
        });
        if (!outcome.modelCalls().isEmpty()) enqueueModelAudit(scope, id, outcome.modelCalls());
        if (outcome.changed()) notifyStop(id);
        return outcome.view();
    }

    private Progress sampleBeforeStop(UUID id) {
        try {
            var progress = runtime.poll(id);
            return progress != null && progress.verifiedProgress() ? progress : null;
        } catch (RemoteFailure unavailable) {
            return null;
        }
    }

    private void notifyStop(UUID id) {
        try {
            runtime.stop(id);
        } catch (RemoteFailure unavailable) {
            LOG.warn("staff_query_loop_stop_notification_unavailable");
        }
    }

    private void enqueueModelAudit(TenantContext scope, UUID id, List<ModelCall> calls) {
        try {
            auditExecutor.execute(() -> saveModelCalls(scope, id, calls));
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            LOG.warn("staff_query_loop_model_audit_queue_full");
        }
    }

    private void enqueueSummary(TenantContext scope, UUID id, List<Integer> indexes) {
        try {
            auditExecutor.execute(() -> saveSummary(scope, id, indexes));
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            LOG.warn("staff_query_loop_summary_queue_full");
        }
    }

    private void saveSummary(TenantContext scope, UUID id, List<Integer> indexes) {
        try (var ignored = TenantContext.bind(scope)) {
            telemetry.executeWithoutResult(tx -> {
                if (!summaryEnabled || !authority.historyEgressEnabled(scope)) return;
                var row = owned(scope, id, false);
                if (row.conversation() == null || row.summaryDeployment() == null) return;
                var anchor = store.conversation(scope, row.conversation(), true);
                var roles = authority.roles(scope);
                permission(scope, roles, anchor);
                permission(scope, roles, row);
                var binding = store.boundContext(id);
                var window = StaffQueryHistory.bound(db, scope, row.conversation(), roles, catalog.digest(),
                        row.historySource(), row.fixed(), binding.ids(), binding.digest());
                if (window == null || indexes.size() > 3 || indexes.stream().distinct().count() != indexes.size()
                        || indexes.stream().anyMatch(i -> i < 0 || i >= window.ids().size())) return;
                var ordered = retainOlderIndexes(indexes, window.ids().size());
                var subset = summarySubset(window.context(), ordered);
                store.rememberSummary(scope, row.conversation(), ordered.stream().map(window.ids()::get).toList(),
                        subset.digest(), subset.json().get("recentTurns").toString());
            });
        } catch (BusinessException unauthorized) {
            // The current scope, source, or anchor is no longer available.
        } catch (DataAccessException | org.springframework.transaction.TransactionException unavailable) {
            LOG.warn("staff_query_loop_summary_store_unavailable");
        }
    }

    private void saveModelCalls(TenantContext scope, UUID id, List<ModelCall> calls) {
        try (var ignored = TenantContext.bind(scope)) {
            telemetry.executeWithoutResult(
                    tx -> {
                        var row = owned(scope, id, false);
                        var prompt = promptVersion(row);
                        var approved = calls.stream().filter(call -> {
                            if ("SUMMARY".equals(call.purpose()))
                                return row.summaryDeployment() != null
                                        && "staff-query-loop-summary-v1".equals(call.promptVersion())
                                        && "deepseek-flash".equals(call.modelId());
                            return prompt.equals(call.promptVersion()) && row.modelId().equals(call.modelId());
                        }).toList();
                        if (!approved.isEmpty()) store.appendModelCalls(scope, id, approved);
                        else LOG.warn("staff_query_loop_model_audit_binding_changed turn={}", id);
                    });
        } catch (DataAccessException | org.springframework.transaction.TransactionException failure) {
            LOG.warn("staff_query_loop_model_audit_unavailable turn={}", id);
        } catch (BusinessException unavailable) {
            // Revocation or expiry after the business transaction also closes this write path.
        }
    }

    private static String promptVersion(LoopTurnStore.Row row) {
        return row.conversation() == null ? "staff-query-loop-reason-v1" : "staff-query-loop-reason-v2";
    }

    private View ingest(
            TenantContext s, UUID id, Progress progress, java.util.concurrent.atomic.AtomicBoolean accepted) {
        if (id.equals(progress.turnId()) && "RUNNING".equals(progress.status())) {
            var current = owned(s, id, false);
            if ("RUNNING".equals(current.status())
                    && !current.overdue()
                    && current.modelCalls() == progress.modelCalls()
                    && Objects.equals(current.activeTool(), progress.activeTool())) {
                View observed = metadata(current);
                if (observed.steps().equals(progress.steps())) {
                    accepted.set(true);
                    return observed;
                }
            }
        }
        var row = owned(s, id, true);
        if (!row.active() && (row.conversation() != null || "CANCELLED".equals(row.status())))
            return metadata(row);
        if (row.active() && row.overdue() && "RUNNING".equals(progress.status()))
            return expire(s, row);
        var persisted = store.steps(id);
        if ("CLARIFY".equals(progress.status())
                && (!clarifyEnabled || row.conversation() == null || progress.clarification() == null
                        || progress.steps().stream().anyMatch(step -> !"OK".equals(step.status()))
                        || row.failedFilters() != null)) return invalidProgress(s, row, persisted);
        var safe = validatedSteps(row, progress);
        if (safe == null) return invalidProgress(s, row, persisted);
        int overlap = Math.min(safe.size(), persisted.size());
        if (!safe.subList(0, overlap).equals(persisted.subList(0, overlap)))
            return invalidProgress(s, row, persisted);
        if (safe.size() < persisted.size() || progress.modelCalls() < row.modelCalls())
            return metadata(row);
        var activeTool = progress.activeTool();
        if (activeTool != null && (activeTool.stepNo() != safe.size() + 1
                || activeTool.stepNo() > catalog.maxToolSteps()
                || !catalog.permitsAny(row.roles(), activeTool.toolId()))) activeTool = null;
        if (row.active()) {
            for (Step step : safe.subList(persisted.size(), safe.size())) store.append(s, id, step);
            if ("RUNNING".equals(progress.status())) {
                if (activeTool == null && row.activeTool() != null
                        && row.activeTool().stepNo() > safe.size()) activeTool = row.activeTool();
                store.advanceRunning(id, progress.modelCalls(), safe.size(), activeTool);
                accepted.set(true);
                return metadata(store.byId(s, id, false));
            }
            String failure =
                    "FAILED".equals(progress.status()) ? safeCode(progress.failureCode()) : null;
            terminate(s, row, progress.status(), failure, safe.size(), progress.modelCalls());
            if (row.conversation() != null) {
                var card = progress.clarification();
                boolean saveDisplay = authority.historyEnabled(s);
                store.saveTerminal(
                        id,
                        !saveDisplay ? null : card == null ? progress.answer() : card.question(),
                        card == null ? null : card.field(),
                        !saveDisplay || card == null ? null : card.options());
                if (saveDisplay && "SUCCEEDED".equals(progress.status()) && authority.historyEgressEnabled(s)) {
                    var title = automaticTitle(row.filters(), safe);
                    if (title != null) store.autoTitle(row.conversation(), title, row.role(), row.catalogDigest());
                }
            }
            row = store.byId(s, id, false);
        }
        if (!row.status().equals(progress.status())
                || !safe.equals(store.steps(id))
                || progress.modelCalls() != row.modelCalls()) return metadata(row);
        accepted.set(true);
        var result = progress.unpaidResult();
        if (result != null
                && (row.unpaidStep() == null
                        || row.unpaidStep() > safe.size()
                        || !StaffToolCatalog.UNPAID.equals(safe.get(row.unpaidStep() - 1).toolId())
                        || !"OK".equals(safe.get(row.unpaidStep() - 1).status()))) result = null;
        var display = display(row);
        return new View(
                id,
                row.status(),
                row.canRetry(),
                row.filters(),
                result,
                metadataMessage(row),
                "LOOP",
                safe,
                row.modelCalls(),
                progress.answer(),
                row.failure(),
                row.conversation(),
                display == null ? null : display.question(),
                display == null ? null : display.content(),
                available(row, display),
                progress.clarification(),
                streamEnabled ? row.activeTool() : null);
    }

    private List<Step> validatedSteps(LoopTurnStore.Row row, Progress progress) {
        if (!row.id().equals(progress.turnId()) || progress.steps().size() > catalog.maxToolSteps()
                || progress.modelCalls() < 0 || progress.modelCalls() > 2 * catalog.maxToolSteps() + 2)
            return null;
        var expectedPrompt = promptVersion(row);
        var safe = new ArrayList<Step>();
        for (Step step : progress.steps()) {
            if (step.stepNo() != safe.size() + 1 || !expectedPrompt.equals(step.promptVersion())) return null;
            if (!catalog.permitsAny(row.roles(), step.toolId())) {
                if (!"REJECTED".equals(step.status())) return null;
                step = new Step(step.stepNo(), "unregistered", step.argsDigest(), step.status(),
                        step.durationMs(), step.promptVersion(), step.startedOffsetMs());
            }
            safe.add(step);
        }
        return safe;
    }

    private static String automaticTitle(Filters filters, List<Step> steps) {
        if (filters != null && steps.stream().anyMatch(s ->
                StaffToolCatalog.UNPAID.equals(s.toolId()) && "OK".equals(s.status())))
            return filters.period() + " 未缴物业费";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.RECEIPTS.equals(s.toolId()) && "OK".equals(s.status())))
            return "物业费收款查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.BILLS.equals(s.toolId()) && "OK".equals(s.status())))
            return "账单明细查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.ARREARS.equals(s.toolId()) && "OK".equals(s.status())))
            return "欠费概况查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.CHARGE_STANDARD.equals(s.toolId()) && "OK".equals(s.status())))
            return "收费标准查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.TASKS.equals(s.toolId()) && "OK".equals(s.status())))
            return "催缴任务查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.AUDIT.equals(s.toolId()) && "OK".equals(s.status())))
            return "审计概况查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.APPROVAL.equals(s.toolId()) && "OK".equals(s.status())))
            return "审批概况查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.AUDIT_EXCEPTION.equals(s.toolId()) && "OK".equals(s.status())))
            return "审计异常处置查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.DASHBOARD.equals(s.toolId()) && "OK".equals(s.status())))
            return "运营看板查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.KNOWLEDGE.equals(s.toolId()) && "OK".equals(s.status())))
            return "制度知识检索";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.WORK_ORDER.equals(s.toolId()) && "OK".equals(s.status())))
            return "工单概况查询";
        if (steps.stream().anyMatch(s -> StaffToolCatalog.CONVERSATION.equals(s.toolId()) && "OK".equals(s.status())))
            return "会话统计查询";
        return null;
    }

    private View invalidProgress(TenantContext s, LoopTurnStore.Row row, List<Step> steps) {
        if (row.active())
            terminate(s, row, "FAILED", "INVALID_PROGRESS", steps.size(), row.modelCalls());
        return metadata(store.byId(s, row.id(), false));
    }

    private void terminate(
            TenantContext s,
            LoopTurnStore.Row row,
            String state,
            String code,
            int steps,
            int calls) {
        if (!store.complete(row.id(), state, code, steps, calls)) return;
        audit.append(
                new OperationsEvent(
                        UUID.randomUUID(),
                        s.tenantId(),
                        s.communityId(),
                        Instant.now(),
                        AuditEventService.DOMAIN_AGENT,
                        AuditEventService.ACTOR_STAFF,
                        s.operatorId(),
                        null,
                        null,
                        "FINANCE_CHAT_" + state,
                        null,
                        "ASSISTANT_FINANCE_TURN",
                        row.id(),
                        null,
                        null,
                        "FAILED".equals(state)
                                ? AuditEventService.RESULT_FAILURE
                                : AuditEventService.RESULT_SUCCESS,
                        null,
                        null,
                        Map.of("engine", "LOOP", "steps", steps, "modelCalls", calls)));
    }

    private View timedOut(TenantContext s, UUID id) {
        return update.execute(
                tx -> {
                    var row = owned(s, id, true);
                    return row.active() && row.overdue() ? expire(s, row) : metadata(row);
                });
    }

    private View expire(TenantContext s, LoopTurnStore.Row row) {
        terminate(
                s,
                row,
                "FAILED",
                "RUNTIME_TIMEOUT",
                store.steps(row.id()).size(),
                row.modelCalls());
        return metadata(store.byId(s, row.id(), false));
    }

    @Scheduled(fixedDelayString = "PT5S", initialDelayString = "PT5S")
    public void sweep() {
        var expired =
                update.execute(
                        tx ->
                                db.query(
                                        "SELECT * FROM assistant_expired_query_loops()",
                                        (r, n) ->
                                                new Expired(
                                                        r.getObject("turn_id", UUID.class),
                                                        new TenantContext(
                                                                r.getObject(
                                                                        "tenant_id", UUID.class),
                                                                r.getObject(
                                                                        "community_id", UUID.class),
                                                                r.getObject(
                                                                        "actor_id", UUID.class)))));
        for (var item : expired) {
            try (var ignored = TenantContext.bind(item.scope())) {
                try {
                    // A browser may have closed after admission. Harvest an already-finished task
                    // instead of recording a false timeout. read() polls without holding a SQL
                    // transaction.
                    read(item.scope(), item.id());
                } catch (BusinessException denied) {
                    update.executeWithoutResult(
                            tx -> {
                                authority.activate(item.scope());
                                LoopTurnStore.Row row;
                                try {
                                    row = store.byId(item.scope(), item.id(), true);
                                } catch (BusinessException gone) {
                                    if (gone.getStatus().value() == 404) return;
                                    throw gone;
                                }
                                if (row.active() && row.overdue())
                                    terminate(
                                            item.scope(),
                                            row,
                                            "FAILED",
                                            "ACCESS_CHANGED",
                                            store.steps(row.id()).size(),
                                            row.modelCalls());
                            });
                }
            }
        }
    }

    private record Expired(UUID id, TenantContext scope) {}

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
    public void removeExpiredReceipts() {
        db.queryForObject("SELECT assistant_forget_query_loop_inputs()", Integer.class);
        db.queryForObject("SELECT assistant_prune_finance_chat_turns()", Integer.class);
        db.queryForObject("SELECT assistant_prune_chat_quota()", Integer.class);
        db.queryForObject("SELECT assistant_prune_chat_summaries()", Integer.class);
    }

    private LoopTurnStore.Row owned(TenantContext s, UUID id, boolean lock) {
        var roles = authority.roles(s);
        authority.requireLegacy(s);
        var row = store.byId(s, id, lock);
        permission(s, roles, row);
        return row;
    }

    private void permission(TenantContext s, List<String> roles, LoopTurnStore.Row row) {
        if (row.loop()) {
            authority.requireLoop(s);
            if (!catalog.available()) throw unavailable();
            authority.requireRoles(roles, row.roles());
            if (!Objects.equals(catalog.digest(), row.catalogDigest()))
                throw LoopToolAuthority.denied();
            if (row.conversation() != null && !StaffQueryHistory.anchorVisible(
                    db, s, row.conversation(), roles, catalog.digest())) throw LoopTurnStore.missing();
        } else if (!finance(roles)) throw LoopToolAuthority.denied();
    }

    private static boolean finance(List<String> roles) {
        return roles.contains("ROLE-001") || roles.contains("ROLE-003");
    }

    private View replay(LoopTurnStore.Row row, FinanceChatCommand command) {
        if (!row.digest().equals(LoopTurnStore.digest(row.id(), command)))
            throw conflict("该请求编号已用于其他提问");
        return metadata(row);
    }

    private View metadata(LoopTurnStore.Row row) {
        var display = display(row);
        return new View(
                row.id(),
                row.status(),
                row.canRetry(),
                row.filters(),
                null,
                metadataMessage(row),
                row.engine(),
                row.loop() ? store.steps(row.id()) : List.of(),
                row.modelCalls(),
                null,
                row.failure(),
                row.conversation(),
                display == null ? null : display.question(),
                display == null ? null : display.content(),
                available(row, display),
                display == null || display.options() == null
                        ? null
                        : "minArrearsDays".equals(row.clarificationField())
                                ? Clarification.overdue(display.options())
                                : Clarification.period(display.options()),
                streamEnabled ? row.activeTool() : null);
    }

    private LoopTurnStore.Display display(LoopTurnStore.Row row) {
        return row.conversation() != null && authority.historyEnabled(row.owner())
                ? store.display(row.id())
                : null;
    }

    private static Boolean available(LoopTurnStore.Row row, LoopTurnStore.Display display) {
        if (row.conversation() == null) return null;
        return display != null && (display.question() != null || display.content() != null);
    }

    private static String safeCode(String code) {
        return code != null && code.matches("[A-Z0-9_]{1,80}") ? code : "RUNTIME_UNAVAILABLE";
    }

    private static String metadataMessage(LoopTurnStore.Row row) {
        return switch (row.status()) {
            case "SUBMITTED" -> "已受理，正在确认执行进度。";
            case "RUNNING" -> "查询进行中。";
            case "CLARIFY" -> "请明确原查询的条件。";
            case "CANCELLED" -> "本轮查询已停止。";
            case "SUCCEEDED" -> "该轮已完成。可重新提问以获取最新明细。";
            default -> failureReason(row.failure())
                    + (row.canRetry() ? "可按原问题重试。" : "如仍需查询，请重新提问。");
        };
    }

    static String failureReason(String failure) {
        return switch (Objects.toString(failure, "")) {
            case "RUNTIME_TIMEOUT", "TURN_TIMEOUT", "TIMEOUT" -> "查询运行超时。";
            case "MODEL_BUDGET" -> "已达到本轮模型调用上限，请重新提问。";
            case "INVALID_MODEL_OUTPUT", "INVALID_DECISION" ->
                    "本轮未能确认模型输出，请重试。";
            case "DEPLOYMENT_CHANGED" -> "当前部署已变更，请管理员重新验证所选型号。";
            case "MODEL_UNAVAILABLE", "MODEL_NOT_FOUND", "MODEL_DISABLED" ->
                    "当前模型服务不可用，请检查模型设置后重试。";
            case "POLICY_DENIED", "PROVIDER_AUTH", "AUTHENTICATION" ->
                    "模型服务未授权，请管理员检查密钥或型号权限。";
            case "INVALID_REQUEST" -> "当前模型不支持所需的查询能力，请检查型号设置。";
            case "RATE_LIMITED", "QUOTA_EXCEEDED" -> "查询额度暂时用完，请稍后再试。";
            case "TOOL_FAILURES", "INCOMPLETE_QUERY", "NO_QUERY_RESULT" ->
                    "部分业务信息未能查实，请核对查询步骤。";
            case "SOURCE_UNAVAILABLE" -> "请选择一次账单编号完整的未缴查询，再查看这些账单的催缴。";
            case "ACCESS_CHANGED" -> "查询权限已变更。";
            case "RESULT_UNKNOWN" -> "本轮结果尚未确认，请重新查询。";
            case "PERMISSION_UNAVAILABLE", "QUERY_LOOP_FAILED", "INVALID_PROGRESS",
                    "RUNTIME_UNAVAILABLE", "PROVIDER_ERROR", "CIRCUIT_OPEN" ->
                    "查询服务暂时不可用，请稍后重试。";
            default -> "查询未完成，请核对已完成步骤。";
        };
    }

    private static BusinessException unavailable() {
        return new BusinessException(
                "SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "查询工具目录暂不可用");
    }

    private static BusinessException conflict(String message) {
        return new BusinessException("FINANCE_CHAT_CONFLICT", HttpStatus.CONFLICT, message);
    }
}
