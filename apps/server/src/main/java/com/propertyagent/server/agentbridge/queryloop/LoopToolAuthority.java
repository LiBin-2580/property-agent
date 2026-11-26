package com.propertyagent.server.agentbridge.queryloop;

import com.propertyagent.server.agentbridge.financechat.FinanceChatService;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Permission decisions always originate in the scoped Java business transaction. */
@Service
public class LoopToolAuthority {
    private final JdbcTemplate db;
    private final InternalAccountQueryService accounts;
    private final StaffToolCatalog catalog;
    private final Set<String> legacyScopes, loopScopes, historyScopes, contextScopes;

    public LoopToolAuthority(
            JdbcTemplate db,
            InternalAccountQueryService accounts,
            StaffToolCatalog catalog,
            @Value("${P017_FINANCE_CHAT_SCOPES:}") String legacyScopes,
            @Value("${P017_QUERY_LOOP_SCOPES:}") String loopScopes,
            @Value("${P017_CHAT_HISTORY_SCOPES:}") String historyScopes,
            @Value("${P017_CHAT_CONTEXT_SCOPES:}") String contextScopes) {
        this.db = db;
        this.accounts = accounts;
        this.catalog = catalog;
        this.legacyScopes = parse(legacyScopes);
        this.loopScopes = parse(loopScopes);
        this.historyScopes = parse(historyScopes);
        this.contextScopes = parse(contextScopes);
    }

    private static Set<String> parse(String raw) {
        if (raw.isBlank()) return Set.of();
        Set<String> scopes = new HashSet<>();
        for (String item : raw.split(",", -1)) {
            String[] ids = item.strip().split("/", -1);
            try {
                if (ids.length != 2) return Set.of();
                String canonical = UUID.fromString(ids[0]) + "/" + UUID.fromString(ids[1]);
                if (!canonical.equalsIgnoreCase(item.strip())) return Set.of();
                scopes.add(canonical);
            } catch (IllegalArgumentException invalid) {
                return Set.of();
            }
        }
        return Set.copyOf(scopes);
    }

    private static String key(TenantContext c) {
        return c.tenantId() + "/" + c.communityId();
    }

    public boolean legacyEnabled(TenantContext c) {
        return legacyScopes.contains(key(c));
    }

    public boolean loopEnabled(TenantContext c) {
        return legacyEnabled(c) && loopScopes.contains(key(c));
    }

    public boolean conversationEnabled(TenantContext c) {
        return loopEnabled(c) && (historyScopes.contains(key(c)) || contextScopes.contains(key(c)));
    }

    public boolean historyEnabled(TenantContext c) {
        return loopEnabled(c) && historyScopes.contains(key(c));
    }

    public boolean historyEgressEnabled(TenantContext c) {
        return historyEnabled(c) && contextScopes.contains(key(c));
    }

    public void requireLegacy(TenantContext c) {
        if (!legacyEnabled(c))
            throw new BusinessException(
                    "FINANCE_CHAT_DISABLED", HttpStatus.FORBIDDEN, "当前小区尚未启用财务对话");
    }

    public void requireLoop(TenantContext c) {
        requireLegacy(c);
        if (!loopEnabled(c))
            throw new BusinessException(
                    "QUERY_LOOP_DISABLED", HttpStatus.FORBIDDEN, "当前小区尚未启用 DeepSeek 查询对话");
    }

    public void activate(TenantContext c) {
        db.queryForMap(
                "SELECT set_config('app.tenant_id',?,true) AS"
                    + " tenant_scope,set_config('app.community_id',?,true) AS"
                    + " community_scope,set_config('app.assistant_actor_id',?,true) AS actor_scope",
                c.tenantId().toString(),
                c.communityId().toString(),
                c.operatorId().toString());
    }

    public List<String> roles(TenantContext c) {
        activate(c);
        List<String> roles =
                accounts.findActiveRolesInScope(c.tenantId(), c.communityId(), c.operatorId());
        if (roles.stream().noneMatch(Set.of("ROLE-001", "ROLE-002", "ROLE-003")::contains))
            throw denied();
        return roles;
    }

    public List<String> queryRoles(List<String> roles) {
        return List.of("ROLE-001", "ROLE-003", "ROLE-002").stream()
                .filter(roles::contains)
                .filter(catalog::hasTools)
                .toList();
    }

    public void requireRoles(List<String> current, List<String> admitted) {
        if (admitted == null || admitted.isEmpty() || !current.containsAll(admitted))
            throw denied();
        for (String role : admitted) if (!catalog.hasTools(role)) throw denied();
    }

    public void requireRole(List<String> current, String admitted) {
        requireRoles(current, admitted == null ? List.of() : List.of(admitted));
    }

    public static BusinessException denied() {
        return new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号没有可用的查询权限");
    }

    public record Grant(
            String role,
            LocalDate asOfDate,
            FinanceChatService.Filters sourceFilters,
            FinanceChatService.Filters retryUnpaidFilters,
            boolean saveSelection,
            List<String> fixedBillNos,
            List<String> roles) {
        public Grant(
                String role,
                LocalDate asOfDate,
                FinanceChatService.Filters sourceFilters,
                FinanceChatService.Filters retryUnpaidFilters,
                boolean saveSelection,
                List<String> fixedBillNos) {
            this(role, asOfDate, sourceFilters, retryUnpaidFilters, saveSelection, fixedBillNos,
                    List.of(role));
        }

        public Grant(
                String role,
                LocalDate day,
                FinanceChatService.Filters source,
                FinanceChatService.Filters pinned) {
            this(role, day, source, pinned, false, null, List.of(role));
        }
    }

    private record Binding(
            Grant grant, UUID conversation, UUID historySource, boolean fixed, UUID sourceTurn,
            List<UUID> contextSources, String contextDigest, String traceDigest) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Grant authorize(UUID turnId, UUID tenantId, UUID communityId, UUID actorId) {
        return grant(turnId, tenantId, communityId, actorId, true);
    }

    private static List<String> parseRoles(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return java.util.Arrays.stream(csv.split(",")).filter(s -> !s.isBlank()).toList();
    }

    /** Fresh publication/egress check. No state will be changed, so it does not lock the turn. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Grant recheck(UUID turnId, UUID tenantId, UUID communityId, UUID actorId) {
        return grant(turnId, tenantId, communityId, actorId, false);
    }

    /**
     * Rerun at most one entire local business read and its transactional metadata on a new
     * snapshot. PostgreSQL 40001 guarantees rollback. Network calls and non-transactional effects
     * must stay outside.
     */
    public static <T> T readWithSerializationRetry(TransactionTemplate tx, Supplier<T> localRead) {
        return readWithSerializationRetry(tx, localRead, 2);
    }

    public static <T> T readWithSerializationRetry(
            TransactionTemplate tx, Supplier<T> localRead, int attempts) {
        boolean ownsTransaction =
                !TransactionSynchronizationManager.isActualTransactionActive()
                        && (tx.getPropagationBehavior()
                                        == TransactionDefinition.PROPAGATION_REQUIRED
                                || tx.getPropagationBehavior()
                                        == TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        for (int attempt = 1; ; attempt++) {
            try {
                return tx.execute(status -> localRead.get());
            } catch (DataAccessException | TransactionException failure) {
                if (!ownsTransaction || attempt >= attempts || !serializationRollback(failure))
                    throw failure;
            }
        }
    }

    private static boolean serializationRollback(Throwable failure) {
        if (failure instanceof TransactionSystemException transaction
                && transaction.getApplicationException() != null) return false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null)
                return "40001".equals(sql.getSQLState());
        }
        return false;
    }

    private Grant grant(UUID turnId, UUID tenantId, UUID communityId, UUID actorId, boolean lock) {
        var scope = new TenantContext(tenantId, communityId, actorId);
        requireLoop(scope);
        var roles = roles(scope);
        var grants =
                db.query(
                        """
SELECT loop_role,loop_as_of_date,loop_source_month,loop_source_as_of,loop_source_days,
       loop_retry_pinned AND loop_last_unpaid_step IS NULL,conversation_id,history_source_id,fixed_selection,source_turn_id,
       array_to_string(context_source_ids,','),context_digest,context_trace_digest,
       array_to_string(coalesce(loop_roles,ARRAY[loop_role]),',')
  FROM assistant_finance_chat_turn WHERE turn_id=? AND tenant_id=? AND community_id=? AND actor_id=?
   AND engine='LOOP' AND status IN ('SUBMITTED','RUNNING') AND loop_deployment IS NOT NULL AND loop_catalog_digest=?
   AND created_at>statement_timestamp()-interval '120 seconds'
"""
                                + (lock ? " FOR UPDATE" : ""),
                        (rs, n) -> {
                            LocalDate month = rs.getObject(3, LocalDate.class);
                            var filters =
                                    month == null
                                            ? null
                                            : new FinanceChatService.Filters(
                                                    YearMonth.from(month).toString(),
                                                    "PROPERTY_FEE",
                                                    rs.getObject(4, LocalDate.class),
                                                    rs.getObject(5, Integer.class));
                            String contextIds = rs.getString(11);
                            String admitted = rs.getString(14);
                            return new Binding(
                                    new Grant(
                                            rs.getString(1),
                                            rs.getObject(2, LocalDate.class),
                                            filters,
                                            rs.getBoolean(6) ? filters : null,
                                            false,
                                            null,
                                            parseRoles(admitted)),
                                    rs.getObject(7, UUID.class),                                    rs.getObject(8, UUID.class),
                                    rs.getBoolean(9),
                                    rs.getObject(10, UUID.class),
                                    contextIds == null || contextIds.isEmpty()
                                            ? List.of()
                                            : java.util.Arrays.stream(contextIds.split(",")).map(UUID::fromString).toList(),
                                    rs.getString(12),
                                    rs.getString(13));
                        },
                        turnId,
                        tenantId,
                        communityId,
                        actorId,
                        catalog.digest());
        if (grants.isEmpty()) throw denied();
        Binding binding = grants.get(0);
        Grant grant = binding.grant();
        requireRoles(roles, grant.roles());
        if (binding.conversation() == null) return grant;
        if (!conversationEnabled(scope)
                || !StaffQueryHistory.anchorVisible(db, scope, binding.conversation(), roles, catalog.digest()))
            throw denied();
        if (!binding.contextSources().isEmpty()
                && (!historyEgressEnabled(scope)
                    || !StaffQueryHistory.stillMatches(db, scope, binding.conversation(), roles, catalog.digest(),
                            binding.historySource(), binding.fixed(), binding.contextSources(), binding.contextDigest())))
            throw denied();
        if (binding.traceDigest() != null
                && !binding.traceDigest().equals(StaffQueryHistory.traceDigest(
                        StaffQueryHistory.traceHints(db, scope, binding.conversation(), roles,
                                catalog, grant.roles(), binding.contextSources()))))
            throw denied();
        List<String> fixed = null;
        var filters = grant.sourceFilters();
        if (binding.historySource() != null) {
            if (!historyEgressEnabled(scope)) throw denied();
            var sources =
                    db.query(
                            """
                    SELECT s.loop_role,s.model_projection::text,s.bill_month,s.as_of_date,s.min_arrears_days,via.loop_role,
                           array_to_string(coalesce(s.loop_roles,ARRAY[s.loop_role]),','),
                           array_to_string(coalesce(via.loop_roles,ARRAY[via.loop_role]),',')
                    FROM assistant_finance_chat_turn s JOIN assistant_finance_chat_turn via
                      USING (tenant_id,community_id,actor_id,conversation_id)
                    WHERE s.tenant_id=? AND s.community_id=? AND s.actor_id=? AND s.conversation_id=?
                      AND s.turn_id=? AND s.engine='LOOP' AND s.status='SUCCEEDED' AND s.loop_catalog_digest=?
                      AND via.turn_id=? AND via.engine='LOOP' AND via.loop_catalog_digest=s.loop_catalog_digest
                      AND via.status IN ('SUCCEEDED','FAILED') AND (via.turn_id=s.turn_id OR via.history_source_id=s.turn_id)
                      AND least(s.created_at,via.created_at)>statement_timestamp()-interval '30 days'
                    """,
                            (rs, n) -> {
                                requireRoles(roles, parseRoles(rs.getString(7)));
                                requireRoles(roles, parseRoles(rs.getString(8)));
                                var month = rs.getObject(3, LocalDate.class);
                                if (month == null) throw denied();
                                var original =
                                        new FinanceChatService.Filters(
                                                YearMonth.from(month).toString(),
                                                "PROPERTY_FEE",
                                                rs.getObject(4, LocalDate.class),
                                                rs.getObject(5, Integer.class));
                                var projected =
                                        StaffQueryLoopClient.Projection.stored(
                                                rs.getString(2), original);
                                if (projected == null) throw denied();
                                return projected;
                            },
                            tenantId,
                            communityId,
                            actorId,
                            binding.conversation(),
                            binding.historySource(),
                            catalog.digest(),
                            binding.sourceTurn());
            if (sources.size() != 1) throw denied();
            filters = sources.get(0).filters();
            if (binding.fixed()) {
                fixed = sources.get(0).billNos();
                if (fixed == null) throw denied();
            }
        }
        return new Grant(
                grant.role(),
                grant.asOfDate(),
                filters,
                grant.retryUnpaidFilters(),
                historyEnabled(scope),
                fixed,
                grant.roles());
    }

    /** Called by the unpaid tool only after a successful read in its authorized transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rememberUnpaid(UUID turnId, int stepNo, FinanceChatService.Filters effective) {
        recordUnpaid(turnId, stepNo, effective, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void rememberUnpaid(
            UUID turnId, int stepNo, FinanceChatService.Filters effective, List<String> selection) {
        var scope = TenantContext.current();
        String projection = null;
        if (scope != null && historyEnabled(scope)) {
            projection =
                    new StaffQueryLoopClient.Projection(
                                    effective.period(),
                                    effective.feeType(),
                                    effective.asOfDate(),
                                    effective.minArrearsDays(),
                                    selection)
                            .json()
                            .toString();
        }
        recordUnpaid(turnId, stepNo, effective, projection);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void rememberSelectionSize(UUID turnId, int stepNo, long total, boolean truncated) {
        db.update("""
                UPDATE assistant_finance_chat_turn SET source_total=?,source_truncated=?
                 WHERE turn_id=? AND loop_last_unpaid_step=? AND model_projection IS NOT NULL
                   AND status IN ('SUBMITTED','RUNNING')
                """, total, truncated, turnId, stepNo);
    }

    private void recordUnpaid(
            UUID turnId, int stepNo, FinanceChatService.Filters effective, String projection) {
        LocalDate month = YearMonth.parse(effective.period()).atDay(1);
        int count =
                db.update(
                        """
UPDATE assistant_finance_chat_turn SET bill_month=?,as_of_date=?,min_arrears_days=?,loop_last_unpaid_step=?,
       model_projection=?::jsonb,source_total=NULL,source_truncated=false,
       loop_failed_unpaid_step=NULL,loop_failed_month=NULL,loop_failed_as_of=NULL,loop_failed_days=NULL
 WHERE turn_id=? AND engine='LOOP' AND status IN ('SUBMITTED','RUNNING')
   AND created_at>statement_timestamp()-interval '120 seconds'
   AND coalesce(loop_failed_unpaid_step,0)<=?
   AND (loop_last_unpaid_step IS NULL OR loop_last_unpaid_step<?
        OR (loop_last_unpaid_step=? AND bill_month=? AND as_of_date=? AND min_arrears_days IS NOT DISTINCT FROM ?
         AND model_projection IS NOT DISTINCT FROM ?::jsonb))
""",
                        month,
                        effective.asOfDate(),
                        effective.minArrearsDays(),
                        stepNo,
                        projection,
                        turnId,
                        stepNo,
                        stepNo,
                        stepNo,
                        month,
                        effective.asOfDate(),
                        effective.minArrearsDays(),
                        projection);
        if (count != 1) throw denied();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void rememberFailedUnpaid(
            UUID turnId, int stepNo, FinanceChatService.Filters effective) {
        var month = YearMonth.parse(effective.period()).atDay(1);
        int updated =
                db.update(
                        """
UPDATE assistant_finance_chat_turn SET loop_failed_unpaid_step=?,loop_failed_month=?,loop_failed_as_of=?,loop_failed_days=?
 WHERE turn_id=? AND engine='LOOP' AND status IN ('SUBMITTED','RUNNING')
   AND created_at>statement_timestamp()-interval '120 seconds'
   AND coalesce(loop_last_unpaid_step,0)<? AND (loop_failed_unpaid_step IS NULL OR loop_failed_unpaid_step<?
        OR (loop_failed_unpaid_step=? AND loop_failed_month=? AND loop_failed_as_of=? AND loop_failed_days IS NOT DISTINCT FROM ?))
""",
                        stepNo,
                        month,
                        effective.asOfDate(),
                        effective.minArrearsDays(),
                        turnId,
                        stepNo,
                        stepNo,
                        stepNo,
                        month,
                        effective.asOfDate(),
                        effective.minArrearsDays());
        if (updated != 1) throw denied();
    }
}
