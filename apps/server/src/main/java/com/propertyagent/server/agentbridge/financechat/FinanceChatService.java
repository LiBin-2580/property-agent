package com.propertyagent.server.agentbridge.financechat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.propertyagent.server.agentbridge.modelsetting.AssistantModelService;
import com.propertyagent.server.agentbridge.queryloop.LoopRetryInput;
import com.propertyagent.server.agentbridge.queryloop.LoopToolAuthority;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.*;
import com.propertyagent.server.agentbridge.queryloop.StaffToolCatalog;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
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
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final LoopTurnStore store;
    private final AuditEventService audit;
    private final LoopToolAuthority authority;
    private final StaffToolCatalog catalog;
    private final AssistantModelService models;
    private final StaffQueryLoopClient runtime;
    private final LoopRetryInput retryInput;
    private final JdbcTemplate db;
    private final Clock clock;
    private final TransactionTemplate admission, update, read;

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
            PlatformTransactionManager transactions) {
        this.store = store;
        this.audit = audit;
        this.authority = authority;
        this.catalog = catalog;
        this.models = models;
        this.runtime = runtime;
        this.retryInput = retryInput;
        this.db = db;
        this.clock = clock;
        admission = new TransactionTemplate(transactions);
        admission.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        update = new TransactionTemplate(transactions);
        read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
    }

    public record Context(
            String sessionContext,
            boolean canQuery,
            boolean enabled,
            boolean loopEnabled,
            boolean canStartLoop,
            boolean catalogAvailable) {}

    public record Receipt(UUID turnId) {}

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
            String failureCode) {}

    private record Admission(View response, Launch launch) {}

    private static final class ConcurrentReceipt extends RuntimeException {}

    public Context context(TenantContext scope, String token) {
        return read.execute(
                tx -> {
                    var roles = authority.roles(scope);
                    boolean old = authority.legacyEnabled(scope),
                            loop = authority.loopEnabled(scope);
                    return new Context(
                            token,
                            old && finance(roles),
                            old,
                            loop,
                            loop && catalog.available() && authority.firstRole(roles) != null,
                            catalog.available());
                });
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

    /**
     * Existing T02 joins this caller's business snapshot. It never polls Runtime or reruns a tool.
     */
    public View readSource(TenantContext scope, UUID id) {
        return read.execute(tx -> metadata(owned(scope, id, false)));
    }

    public View submit(TenantContext scope, UUID key, FinanceChatCommand command) {
        Admission accepted;
        try {
            accepted = admission.execute(tx -> reserve(scope, key, command));
        } catch (ConcurrentReceipt collision) {
            return read.execute(
                    tx -> {
                        var roles = authority.roles(scope);
                        authority.requireLegacy(scope);
                        var row = store.byKey(scope, key);
                        if (row == null) throw conflict("请重新核对原请求回执");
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
            fingerprint = runtime.profile(launch.modelId());
        } catch (RemoteFailure error) {
            return rejectLaunch(scope, launch.turnId(), error.code());
        }
        if (launch.deploymentFingerprint() != null
                && !launch.deploymentFingerprint().equals(fingerprint))
            return rejectLaunch(scope, launch.turnId(), "DEPLOYMENT_CHANGED");
        Boolean pinned =
                update.execute(
                        tx -> {
                            var row = owned(scope, launch.turnId(), true);
                            return row.active()
                                    && !row.overdue()
                                    && store.pin(row.id(), fingerprint);
                        });
        if (!Boolean.TRUE.equals(pinned)) return readSource(scope, launch.turnId());
        try {
            runtime.start(launch.pinned(fingerprint));
        } catch (RemoteFailure failure) {
            // Unknown transport outcome is never a new task or a second POST. Poll the admitted ID.
            if (!failure.definite()) return readSource(scope, launch.turnId());
            return rejectLaunch(scope, launch.turnId(), failure.code());
        }
        return update.execute(
                tx -> {
                    var row = owned(scope, launch.turnId(), true);
                    if (row.active()) store.setRunning(row.id());
                    return metadata(store.byId(scope, row.id(), false));
                });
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
        String role = authority.firstRole(roles);
        if (role == null) throw LoopToolAuthority.denied();
        String question = c.question();
        LocalDate asOf = LocalDate.now(clock.withZone(SHANGHAI));
        Filters source = origin == null ? null : origin.filters();
        boolean pinRetry = false;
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
        } else if (origin != null && !"SUCCEEDED".equals(origin.status()))
            throw conflict("请选择已成功的查询作为来源");
        var model = models.bindQueryLoop(scope);
        UUID id = UUID.randomUUID();
        byte[] protectedInput = retryInput.seal(question, scope, id);
        try {
            if (!store.reserve(
                    id,
                    scope,
                    key,
                    c,
                    model,
                    role,
                    catalog.digest(),
                    asOf,
                    source,
                    pinRetry,
                    protectedInput)) throw new ConcurrentReceipt();
        } catch (DataAccessException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause())
                if (cause instanceof SQLException sql && "40001".equals(sql.getSQLState()))
                    throw new ConcurrentReceipt();
            throw failure;
        }
        return new Admission(
                null,
                new Launch(
                        id,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        role,
                        question,
                        model.modelId(),
                        model.revision(),
                        model.deployment(),
                        catalog.version(),
                        catalog.digest(),
                        source,
                        asOf));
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
        if ("DEPLOYMENT_CHANGED".equals(code))
            throw new BusinessException(code, HttpStatus.CONFLICT, "部署已变更，请在模型设置中重新验证");
        return view;
    }

    public View read(TenantContext s, UUID id) {
        var old = read.execute(tx -> owned(s, id, false));
        if (!old.loop() || "FAILED".equals(old.status()))
            return read.execute(tx -> metadata(owned(s, id, false)));
        Progress progress;
        try {
            progress = runtime.poll(id);
        } catch (RemoteFailure e) {
            return old.active() && old.overdue() ? timedOut(s, id) : readSource(s, id);
        }
        if (progress == null)
            return old.active() && old.overdue() ? timedOut(s, id) : readSource(s, id);
        var answer = update.execute(tx -> ingest(s, id, progress));
        if (answer.answer() != null || answer.result() != null)
            read.executeWithoutResult(tx -> owned(s, id, false));
        return answer;
    }

    private View ingest(TenantContext s, UUID id, Progress progress) {
        if (id.equals(progress.turnId()) && "RUNNING".equals(progress.status())) {
            var current = owned(s, id, false);
            if ("RUNNING".equals(current.status())
                    && !current.overdue()
                    && current.modelCalls() == progress.modelCalls()) {
                View observed = metadata(current);
                if (observed.steps().equals(progress.steps())) return observed;
            }
        }
        var row = owned(s, id, true);
        if (row.active() && row.overdue() && "RUNNING".equals(progress.status()))
            return expire(s, row);
        var persisted = store.steps(id);
        if (!progress.turnId().equals(id)
                || progress.steps().size() > catalog.maxToolSteps()
                || progress.modelCalls() > 2 * catalog.maxToolSteps() + 2)
            return invalidProgress(s, row, persisted);
        var safe = new ArrayList<Step>();
        for (Step step : progress.steps()) {
            if (!catalog.permits(row.role(), step.toolId())) {
                if (!"REJECTED".equals(step.status())) return invalidProgress(s, row, persisted);
                step =
                        new Step(
                                step.stepNo(),
                                "unregistered",
                                step.argsDigest(),
                                step.status(),
                                step.durationMs(),
                                step.promptVersion());
            }
            safe.add(step);
        }
        int overlap = Math.min(safe.size(), persisted.size());
        if (!safe.subList(0, overlap).equals(persisted.subList(0, overlap)))
            return invalidProgress(s, row, persisted);
        if (safe.size() < persisted.size() || progress.modelCalls() < row.modelCalls())
            return metadata(row);
        if (row.active()) {
            for (Step step : safe.subList(persisted.size(), safe.size())) store.append(s, id, step);
            if ("RUNNING".equals(progress.status())) {
                store.advanceRunning(id, progress.modelCalls());
                return metadata(store.byId(s, id, false));
            }
            String failure =
                    "FAILED".equals(progress.status()) ? safeCode(progress.failureCode()) : null;
            terminate(s, row, progress.status(), failure, safe.size(), progress.modelCalls());
            row = store.byId(s, id, false);
        }
        if (!row.status().equals(progress.status())
                || !safe.equals(store.steps(id))
                || progress.modelCalls() != row.modelCalls()) return metadata(row);
        var result = progress.unpaidResult();
        if (result != null
                && (row.unpaidStep() == null
                        || row.unpaidStep() > safe.size()
                        || !StaffToolCatalog.UNPAID.equals(safe.get(row.unpaidStep() - 1).toolId())
                        || !"OK".equals(safe.get(row.unpaidStep() - 1).status()))) result = null;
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
                row.failure());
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
                    if (denied.getStatus().value() == 404) continue;
                    update.executeWithoutResult(
                            tx -> {
                                authority.activate(item.scope());
                                var row = store.byId(item.scope(), item.id(), true);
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
            authority.requireRole(roles, row.role());
            if (!Objects.equals(catalog.digest(), row.catalogDigest()))
                throw LoopToolAuthority.denied();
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
                row.failure());
    }

    private static String safeCode(String code) {
        return code != null && code.matches("[A-Z0-9_]{1,80}") ? code : "RUNTIME_UNAVAILABLE";
    }

    private static String metadataMessage(LoopTurnStore.Row row) {
        return switch (row.status()) {
            case "SUBMITTED" -> "已受理，正在确认执行进度。";
            case "RUNNING" -> "查询进行中。";
            case "CLARIFY" -> "请明确原查询的条件。";
            case "SUCCEEDED" -> "该轮已完成。可重新提问以获取最新明细。";
            default -> {
                String reason = switch (Objects.toString(row.failure(), "")) {
                    case "RUNTIME_TIMEOUT", "TURN_TIMEOUT" -> "查询运行超时。";
                    case "MODEL_BUDGET", "INVALID_DECISION" -> "本轮未能完成模型解析。";
                    case "DEPLOYMENT_CHANGED" -> "当前部署已变更，请管理员重新验证所选型号。";
                    case "TOOL_FAILURES", "INCOMPLETE_QUERY", "NO_QUERY_RESULT" ->
                            "部分业务信息未能查实，请核对查询步骤。";
                    case "ACCESS_CHANGED" -> "查询权限已变更。";
                    default -> "查询未完成，请核对已完成步骤。";
                };
                yield reason + (row.canRetry() ? "可按原问题重试。" : "如仍需查询，请重新提问。");
            }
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
