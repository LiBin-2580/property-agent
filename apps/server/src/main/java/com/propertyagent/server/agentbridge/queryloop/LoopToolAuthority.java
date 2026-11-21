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
    private final Set<String> legacyScopes, loopScopes;

    public LoopToolAuthority(
            JdbcTemplate db,
            InternalAccountQueryService accounts,
            StaffToolCatalog catalog,
            @Value("${P017_FINANCE_CHAT_SCOPES:}") String legacyScopes,
            @Value("${P017_QUERY_LOOP_SCOPES:}") String loopScopes) {
        this.db = db;
        this.accounts = accounts;
        this.catalog = catalog;
        this.legacyScopes = parse(legacyScopes);
        this.loopScopes = parse(loopScopes);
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

    public String firstRole(List<String> roles) {
        for (String role : List.of("ROLE-001", "ROLE-003", "ROLE-002")) {
            if (roles.contains(role) && catalog.hasTools(role)) return role;
        }
        return null;
    }

    public void requireRole(List<String> current, String admitted) {
        if (!current.contains(admitted) || !catalog.hasTools(admitted)) throw denied();
    }

    public static BusinessException denied() {
        return new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号没有可用的查询权限");
    }

    public record Grant(
            String role,
            LocalDate asOfDate,
            FinanceChatService.Filters sourceFilters,
            FinanceChatService.Filters retryUnpaidFilters) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Grant authorize(UUID turnId, UUID tenantId, UUID communityId, UUID actorId) {
        return grant(turnId, tenantId, communityId, actorId, true);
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
        boolean ownsTransaction =
                !TransactionSynchronizationManager.isActualTransactionActive()
                        && (tx.getPropagationBehavior()
                                        == TransactionDefinition.PROPAGATION_REQUIRED
                                || tx.getPropagationBehavior()
                                        == TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            return tx.execute(status -> localRead.get());
        } catch (DataAccessException | TransactionException failure) {
            if (!ownsTransaction || !serializationRollback(failure)) throw failure;
        }
        return tx.execute(status -> localRead.get());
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
       loop_retry_pinned AND loop_last_unpaid_step IS NULL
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
                            return new Grant(
                                    rs.getString(1),
                                    rs.getObject(2, LocalDate.class),
                                    filters,
                                    rs.getBoolean(6) ? filters : null);
                        },
                        turnId,
                        tenantId,
                        communityId,
                        actorId,
                        catalog.digest());
        if (grants.isEmpty()) throw denied();
        Grant grant = grants.get(0);
        requireRole(roles, grant.role());
        return grant;
    }

    /** Called by the unpaid tool only after a successful read in its authorized transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rememberUnpaid(UUID turnId, int stepNo, FinanceChatService.Filters effective) {
        LocalDate month = YearMonth.parse(effective.period()).atDay(1);
        int count =
                db.update(
                        """
UPDATE assistant_finance_chat_turn SET bill_month=?,as_of_date=?,min_arrears_days=?,loop_last_unpaid_step=?,
       loop_failed_unpaid_step=NULL,loop_failed_month=NULL,loop_failed_as_of=NULL,loop_failed_days=NULL
 WHERE turn_id=? AND engine='LOOP' AND status IN ('SUBMITTED','RUNNING')
   AND created_at>statement_timestamp()-interval '120 seconds'
   AND coalesce(loop_failed_unpaid_step,0)<=?
   AND (loop_last_unpaid_step IS NULL OR loop_last_unpaid_step<?
        OR (loop_last_unpaid_step=? AND bill_month=? AND as_of_date=? AND min_arrears_days IS NOT DISTINCT FROM ?))
""",
                        month,
                        effective.asOfDate(),
                        effective.minArrearsDays(),
                        stepNo,
                        turnId,
                        stepNo,
                        stepNo,
                        stepNo,
                        month,
                        effective.asOfDate(),
                        effective.minArrearsDays());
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
