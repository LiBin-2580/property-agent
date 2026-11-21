package com.propertyagent.server.agentbridge.financechat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class FinanceChatService {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String CLARIFY_MESSAGE = "请说明要查哪个月的未缴物业费，或在成功的查询后说明逾期满多少天。";
    private static final String FAILED_MESSAGE = "本次账单读取失败，可以按原条件重试。";
    private static final String COMPLETED_MESSAGE = "该轮已完成。明细仅在当次授权查询时返回，可重新提问查看最新数据。";
    private static final String COLUMNS =
            "turn_id,request_digest,status,bill_month,as_of_date,min_arrears_days";
    private static final String VISIBLE =
            " FROM assistant_finance_chat_turn WHERE tenant_id=? AND community_id=? AND actor_id=?"
                    + " AND created_at >= statement_timestamp() - interval '30 days' AND ";

    private final JdbcTemplate db;
    private final InternalAccountQueryService accounts;
    private final AuditEventService audit;
    private final StaffUnpaidQuery billing;
    private final FinanceChatInterpreter interpreter;
    private final Clock clock;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final Set<String> enabledScopes;

    public FinanceChatService(
            JdbcTemplate db,
            InternalAccountQueryService accounts,
            AuditEventService audit,
            StaffUnpaidQuery billing,
            FinanceChatInterpreter interpreter,
            Clock clock,
            PlatformTransactionManager transactions,
            @Value("${P017_FINANCE_CHAT_SCOPES:}") String enabledScopes) {
        this.db = db;
        this.accounts = accounts;
        this.audit = audit;
        this.billing = billing;
        this.interpreter = interpreter;
        this.clock = clock;
        this.enabledScopes = parseScopes(enabledScopes);
        this.write = new TransactionTemplate(transactions);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.read = new TransactionTemplate(transactions);
        this.read.setReadOnly(true);
    }

    private static Set<String> parseScopes(String configured) {
        Set<String> allowed = new HashSet<>();
        for (String entry : configured.split(",", -1)) {
            String[] ids = entry.strip().split("/", -1);
            if (ids.length != 2) return Set.of();
            try {
                String canonical = UUID.fromString(ids[0]) + "/" + UUID.fromString(ids[1]);
                if (!canonical.equalsIgnoreCase(entry.strip())) return Set.of();
                allowed.add(canonical);
            } catch (IllegalArgumentException invalid) {
                return Set.of();
            }
        }
        return Set.copyOf(allowed);
    }

    private boolean enabled(TenantContext scope) {
        return enabledScopes.contains(scope.tenantId() + "/" + scope.communityId());
    }

    private void requireEnabled(TenantContext scope) {
        if (!enabled(scope)) {
            throw new BusinessException(
                    "FINANCE_CHAT_DISABLED", HttpStatus.FORBIDDEN, "当前小区尚未启用财务对话");
        }
    }

    public record Context(String sessionContext, boolean canQuery, boolean enabled) {}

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
            String message) {}

    private record Stored(UUID id, String digest, String status, Filters filters) {
        View metadata() {
            return switch (status) {
                case "SUCCEEDED" -> new View(id, status, false, filters, null, COMPLETED_MESSAGE);
                case "FAILED" -> new View(id, status, true, filters, null, FAILED_MESSAGE);
                case "CLARIFY" -> new View(id, status, false, null, null, CLARIFY_MESSAGE);
                default -> throw new IllegalStateException("Unfinished transaction receipt");
            };
        }
    }

    @Transactional(readOnly = true)
    public Context context(TenantContext scope, String token) {
        boolean finance = checkStaff(scope);
        boolean enabled = enabled(scope);
        return new Context(token, enabled && finance, enabled);
    }

    @Transactional(readOnly = true)
    public View read(TenantContext scope, UUID turnId) {
        requireEnabled(scope);
        boolean allowed = checkStaff(scope);
        var stored = owned(scope, turnId);
        requireFinance(allowed);
        return stored.metadata();
    }

    @Transactional(readOnly = true)
    public Receipt receipt(TenantContext scope, UUID requestKey) {
        requireEnabled(scope);
        boolean allowed = checkStaff(scope);
        Stored stored = byKey(scope, requestKey);
        if (stored == null) throw missing();
        requireFinance(allowed);
        return new Receipt(stored.id());
    }

    public View submit(TenantContext scope, UUID key, FinanceChatCommand command) {
        requireEnabled(scope);
        View answer;
        try {
            answer = write.execute(tx -> run(tx, scope, key, command));
        } catch (ConcurrentReceipt previous) {
            // PostgreSQL RR does not expose the winning insert in the losing snapshot.
            answer =
                    read.execute(
                            tx -> {
                                requireFinance(checkStaff(scope));
                                Stored stored = byKey(scope, key);
                                if (stored == null) throw conflict("请重新核对查询回执");
                                return replay(stored, command);
                            });
        }
        // A role can change while the ledger is being read. Release values only after commit
        // and another check in a fresh snapshot; receipt/metadata paths already check on read.
        if (answer.result() != null)
            read.executeWithoutResult(tx -> requireFinance(checkStaff(scope)));
        return answer;
    }

    private View run(
            TransactionStatus tx, TenantContext scope, UUID key, FinanceChatCommand command) {
        boolean allowed = checkStaff(scope);
        Stored origin = command.source() == null ? null : owned(scope, command.source());
        requireFinance(allowed);
        var existing = byKey(scope, key);
        if (existing != null) return replay(existing, command);

        UUID id = UUID.randomUUID();
        if (!reserve(id, scope, key, command)) throw new ConcurrentReceipt();
        Filters filters;
        if ("RETRY".equals(command.mode())) {
            if (origin == null || !"FAILED".equals(origin.status())) throw conflict("只有失败的查询可以重试");
            filters = origin.filters();
        } else {
            var intent = interpreter.interpret(command.question());
            filters =
                    switch (intent.kind()) {
                        case "UNPAID" -> {
                            LocalDate asOf = LocalDate.now(clock.withZone(SHANGHAI));
                            int year = intent.year() == null ? asOf.getYear() : intent.year();
                            try {
                                yield year < 1 || year > 9999 || intent.month() == null
                                        ? null
                                        : new Filters(
                                                YearMonth.of(year, intent.month()).toString(),
                                                "PROPERTY_FEE",
                                                asOf,
                                                null);
                            } catch (DateTimeException invalid) {
                                yield null;
                            }
                        }
                        case "OVERDUE" -> {
                            if (origin == null
                                    || !"SUCCEEDED".equals(origin.status())
                                    || intent.days() == null
                                    || intent.days() < 0) yield null;
                            Filters prior = origin.filters();
                            yield new Filters(
                                    prior.period(),
                                    prior.feeType(),
                                    prior.asOfDate(),
                                    intent.days());
                        }
                        default -> null;
                    };
        }
        if (filters == null) return finish(scope, id, command.mode(), "CLARIFY", null, null);
        StaffUnpaidQuery.Result result;
        Object savepoint = tx.createSavepoint();
        try {
            db.execute("SET LOCAL lock_timeout='1200ms'");
            db.execute("SET LOCAL statement_timeout='5s'");
            result =
                    billing.read(
                            YearMonth.parse(filters.period()),
                            filters.asOfDate(),
                            filters.minArrearsDays());
        } catch (DataAccessException failure) {
            if (!temporary(failure)) throw failure;
            // A lock/statement timeout aborts the PG transaction until this savepoint is restored.
            tx.rollbackToSavepoint(savepoint);
            tx.releaseSavepoint(savepoint);
            return finish(scope, id, command.mode(), "FAILED", filters, null);
        }
        tx.releaseSavepoint(savepoint);
        return finish(scope, id, command.mode(), "SUCCEEDED", filters, result);
    }

    private boolean reserve(UUID id, TenantContext scope, UUID key, FinanceChatCommand c) {
        try {
            return db.update(
                            """
INSERT INTO assistant_finance_chat_turn(turn_id,tenant_id,community_id,actor_id,
    request_key,request_digest,mode,source_turn_id,status)
VALUES (?,?,?,?,?,?,?,?,'PENDING')
ON CONFLICT (tenant_id,community_id,actor_id,request_key) DO NOTHING
""",
                            id,
                            scope.tenantId(),
                            scope.communityId(),
                            scope.operatorId(),
                            key,
                            digest(id, c),
                            c.mode(),
                            c.source())
                    == 1;
        } catch (DataAccessException collision) {
            if (sqlState(collision, "40001")) throw new ConcurrentReceipt();
            throw collision;
        }
    }

    private View finish(
            TenantContext scope,
            UUID id,
            String mode,
            String status,
            Filters filters,
            StaffUnpaidQuery.Result result) {
        int updated =
                db.update(
                        """
UPDATE assistant_finance_chat_turn SET status=?, bill_month=?, as_of_date=?, min_arrears_days=?
WHERE turn_id=? AND status='PENDING'
""",
                        status,
                        filters == null ? null : YearMonth.parse(filters.period()).atDay(1),
                        filters == null ? null : filters.asOfDate(),
                        filters == null ? null : filters.minArrearsDays(),
                        id);
        if (updated != 1) throw new IllegalStateException("Missing finance chat receipt");
        boolean failed = "FAILED".equals(status);
        audit.append(
                new OperationsEvent(
                        UUID.randomUUID(),
                        scope.tenantId(),
                        scope.communityId(),
                        Instant.now(),
                        AuditEventService.DOMAIN_AGENT,
                        AuditEventService.ACTOR_STAFF,
                        scope.operatorId(),
                        null,
                        null,
                        "FINANCE_CHAT_" + status,
                        null,
                        "ASSISTANT_FINANCE_TURN",
                        id,
                        null,
                        null,
                        failed
                                ? AuditEventService.RESULT_FAILURE
                                : AuditEventService.RESULT_SUCCESS,
                        null,
                        null,
                        Map.of("mode", mode)));
        if (result != null) return new View(id, status, false, filters, result, null);
        return new Stored(id, null, status, filters).metadata();
    }

    private boolean checkStaff(TenantContext scope) {
        db.queryForMap(
                """
                SELECT set_config('app.tenant_id',?,true) AS tenant_scope,
                       set_config('app.community_id',?,true) AS community_scope,
                       set_config('app.assistant_actor_id',?,true) AS actor_scope
                """,
                scope.tenantId().toString(),
                scope.communityId().toString(),
                scope.operatorId().toString());
        var roles =
                accounts.findActiveRolesInScope(
                        scope.tenantId(), scope.communityId(), scope.operatorId());
        boolean finance = roles.contains("ROLE-001") || roles.contains("ROLE-003");
        if (!finance && !roles.contains("ROLE-002")) throw forbidden();
        return finance;
    }

    private Stored owned(TenantContext scope, UUID id) {
        List<Stored> rows =
                db.query(
                        "SELECT " + COLUMNS + VISIBLE + "turn_id=?",
                        this::map,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        id);
        if (rows.isEmpty()) throw missing();
        return rows.get(0);
    }

    private Stored byKey(TenantContext scope, UUID key) {
        List<Stored> rows =
                db.query(
                        "SELECT " + COLUMNS + VISIBLE + "request_key=?",
                        this::map,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Stored map(ResultSet row, int index) throws SQLException {
        LocalDate month = row.getObject("bill_month", LocalDate.class);
        Filters filters =
                month == null
                        ? null
                        : new Filters(
                                YearMonth.from(month).toString(),
                                "PROPERTY_FEE",
                                row.getObject("as_of_date", LocalDate.class),
                                row.getObject("min_arrears_days", Integer.class));
        return new Stored(
                row.getObject("turn_id", UUID.class),
                row.getString("request_digest"),
                row.getString("status"),
                filters);
    }

    private static String digest(UUID id, FinanceChatCommand command) {
        // Salt per receipt so identical questions cannot be correlated via stored equality.
        String content =
                id
                        + "/"
                        + command.mode()
                        + "/"
                        + command.source()
                        + "/"
                        + (command.question() == null ? "" : command.question());
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static View replay(Stored stored, FinanceChatCommand command) {
        if (!stored.digest().equals(digest(stored.id(), command))) throw conflict("该请求编号已用于其他提问");
        return stored.metadata();
    }

    private static boolean sqlState(Throwable error, String state) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && state.equals(sql.getSQLState())) return true;
        }
        return false;
    }

    private static boolean temporary(DataAccessException error) {
        return sqlState(error, "55P03")
                || sqlState(error, "57014")
                || error instanceof org.springframework.dao.TransientDataAccessException;
    }

    private static final class ConcurrentReceipt extends RuntimeException {}

    private static void requireFinance(boolean allowed) {
        if (!allowed) throw forbidden();
    }

    private static BusinessException forbidden() {
        return new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号无权查询本小区财务明细");
    }

    private static BusinessException missing() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "找不到当前账号的查询记录");
    }

    private static BusinessException conflict(String message) {
        return new BusinessException("FINANCE_CHAT_CONFLICT", HttpStatus.CONFLICT, message);
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
    public void removeExpiredReceipts() {
        db.queryForObject("SELECT assistant_prune_finance_chat_turns()", Integer.class);
    }
}
