package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.agentbridge.modelsetting.AssistantModelService.QueryLoopBinding;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.Step;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Repository
class LoopTurnStore {
    static final String COLUMNS =
            """
turn_id,request_digest,engine,status,bill_month,as_of_date,min_arrears_days,
loop_role,loop_as_of_date,loop_source_month,loop_source_as_of,loop_source_days,
loop_model_calls,loop_failure,loop_last_unpaid_step,loop_catalog_digest,loop_retry_pinned,
loop_failed_month,loop_failed_as_of,loop_failed_days,
(loop_retry_cipher IS NOT NULL AND created_at>statement_timestamp()-interval '24 hours') AS retry_available,
(created_at<=statement_timestamp()-interval '120 seconds') AS overdue
""";
    private static final String VISIBLE =
            " FROM assistant_finance_chat_turn WHERE tenant_id=? AND community_id=? AND actor_id=? "
                    + "AND created_at>=statement_timestamp()-interval '30 days' AND ";

    record Row(
            UUID id,
            String digest,
            String engine,
            String status,
            FinanceChatService.Filters filters,
            String role,
            LocalDate asOf,
            FinanceChatService.Filters source,
            int modelCalls,
            String failure,
            Integer unpaidStep,
            String catalogDigest,
            boolean retryAvailable,
            boolean overdue,
            FinanceChatService.Filters failedFilters,
            boolean pinnedRetry) {
        boolean loop() {
            return "LOOP".equals(engine);
        }

        boolean active() {
            return "RUNNING".equals(status) || "SUBMITTED".equals(status);
        }

        boolean canRetry() {
            return "FAILED".equals(status) && (loop() ? retryAvailable : filters != null);
        }
    }

    private final JdbcTemplate db;

    LoopTurnStore(JdbcTemplate db) {
        this.db = db;
    }

    Row byId(TenantContext s, UUID id, boolean lock) {
        var list =
                db.query(
                        "SELECT " + COLUMNS + VISIBLE + "turn_id=?" + (lock ? " FOR UPDATE" : ""),
                        LoopTurnStore::row,
                        s.tenantId(),
                        s.communityId(),
                        s.operatorId(),
                        id);
        if (list.isEmpty()) throw missing();
        return list.get(0);
    }

    Row byKey(TenantContext s, UUID key) {
        var list =
                db.query(
                        "SELECT " + COLUMNS + VISIBLE + "request_key=?",
                        LoopTurnStore::row,
                        s.tenantId(),
                        s.communityId(),
                        s.operatorId(),
                        key);
        return list.isEmpty() ? null : list.get(0);
    }

    static BusinessException missing() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "找不到当前账号的查询记录");
    }

    private static FinanceChatService.Filters filters(
            ResultSet r, String mo, String day, String min) throws SQLException {
        var month = r.getObject(mo, LocalDate.class);
        return month == null
                ? null
                : new FinanceChatService.Filters(
                        YearMonth.from(month).toString(),
                        "PROPERTY_FEE",
                        r.getObject(day, LocalDate.class),
                        r.getObject(min, Integer.class));
    }

    private static Row row(ResultSet r, int n) throws SQLException {
        return new Row(
                r.getObject("turn_id", UUID.class),
                r.getString("request_digest"),
                r.getString("engine"),
                r.getString("status"),
                filters(r, "bill_month", "as_of_date", "min_arrears_days"),
                r.getString("loop_role"),
                r.getObject("loop_as_of_date", LocalDate.class),
                filters(r, "loop_source_month", "loop_source_as_of", "loop_source_days"),
                r.getInt("loop_model_calls"),
                r.getString("loop_failure"),
                r.getObject("loop_last_unpaid_step", Integer.class),
                r.getString("loop_catalog_digest"),
                r.getBoolean("retry_available"),
                r.getBoolean("overdue"),
                filters(r, "loop_failed_month", "loop_failed_as_of", "loop_failed_days"),
                r.getBoolean("loop_retry_pinned"));
    }

    boolean reserve(
            UUID id,
            TenantContext s,
            UUID key,
            FinanceChatCommand c,
            QueryLoopBinding b,
            String role,
            String cat,
            LocalDate day,
            FinanceChatService.Filters source,
            boolean pinned,
            byte[] cipher) {
        return db.update(
                        """
INSERT INTO assistant_finance_chat_turn(turn_id,tenant_id,community_id,actor_id,request_key,request_digest,
mode,source_turn_id,engine,status,loop_role,loop_model_id,loop_model_revision,loop_deployment,loop_catalog_digest,
loop_as_of_date,loop_source_month,loop_source_as_of,loop_source_days,loop_retry_pinned,loop_retry_cipher)
VALUES (?,?,?,?,?,?,?,?,'LOOP','SUBMITTED',?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (tenant_id,community_id,actor_id,request_key) DO NOTHING
""",
                        id,
                        s.tenantId(),
                        s.communityId(),
                        s.operatorId(),
                        key,
                        digest(id, c),
                        c.mode(),
                        c.source(),
                        role,
                        b.modelId(),
                        b.revision(),
                        b.deployment(),
                        cat,
                        day,
                        source == null ? null : YearMonth.parse(source.period()).atDay(1),
                        source == null ? null : source.asOfDate(),
                        source == null ? null : source.minArrearsDays(),
                        pinned,
                        cipher)
                == 1;
    }

    byte[] retryBytes(UUID id) {
        return db.queryForObject(
                "SELECT loop_retry_cipher FROM assistant_finance_chat_turn WHERE turn_id=? AND"
                        + " created_at>statement_timestamp()-interval '24 hours'",
                byte[].class,
                id);
    }

    boolean pin(UUID id, String fingerprint) {
        return db.update(
                        """
UPDATE assistant_finance_chat_turn SET loop_deployment=?
WHERE turn_id=? AND status='SUBMITTED' AND engine='LOOP' AND (loop_deployment IS NULL OR loop_deployment=?)
AND created_at>statement_timestamp()-interval '120 seconds'
""",
                        fingerprint,
                        id,
                        fingerprint)
                == 1;
    }

    void setRunning(UUID id) {
        db.update(
                "UPDATE assistant_finance_chat_turn SET status='RUNNING' WHERE turn_id=? AND"
                        + " status='SUBMITTED'",
                id);
    }

    void advanceRunning(UUID id, int n) {
        db.update(
                "UPDATE assistant_finance_chat_turn SET status='RUNNING',"
                        + " loop_model_calls=greatest(loop_model_calls,?) WHERE turn_id=?"
                        + " AND (status='SUBMITTED' OR (status='RUNNING' AND loop_model_calls<?))",
                n,
                id,
                n);
    }

    boolean complete(UUID id, String status, String code, int n, int calls) {
        return db.update(
                        """
UPDATE assistant_finance_chat_turn SET status=?,loop_failure=?,final_step_count=?,loop_model_calls=greatest(loop_model_calls,?),
       loop_retry_cipher=CASE WHEN ?='SUCCEEDED' THEN NULL ELSE loop_retry_cipher END
 WHERE turn_id=? AND engine='LOOP' AND status IN ('SUBMITTED','RUNNING')
""",
                        status,
                        code,
                        n,
                        calls,
                        status,
                        id)
                == 1;
    }

    List<Step> steps(UUID id) {
        return db.query(
                """
SELECT step_no,tool_id,args_digest,status,duration_ms,prompt_version FROM assistant_chat_step WHERE turn_id=? ORDER BY step_no
""",
                (r, n) ->
                        new Step(
                                r.getInt(1),
                                r.getString(2),
                                r.getString(3),
                                r.getString(4),
                                r.getInt(5),
                                r.getString(6)),
                id);
    }

    void append(TenantContext s, UUID id, Step st) {
        db.update(
                """
INSERT INTO assistant_chat_step(tenant_id,community_id,actor_id,turn_id,step_no,tool_id,args_digest,status,duration_ms,prompt_version)
VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(turn_id,step_no) DO NOTHING
""",
                s.tenantId(),
                s.communityId(),
                s.operatorId(),
                id,
                st.stepNo(),
                st.toolId(),
                st.argsDigest(),
                st.status(),
                st.durationMs(),
                st.promptVersion());
    }

    static String digest(UUID id, FinanceChatCommand c) {
        var content =
                id
                        + "/"
                        + c.mode()
                        + "/"
                        + c.source()
                        + "/"
                        + (c.question() == null ? "" : c.question());
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
