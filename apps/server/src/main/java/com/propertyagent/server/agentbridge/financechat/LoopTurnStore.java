package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.agentbridge.modelsetting.AssistantModelService.QueryLoopBinding;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.ActiveTool;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.ModelCall;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.Projection;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.Step;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Repository
class LoopTurnStore {
    static final String COLUMNS =
            """
turn_id,tenant_id,community_id,actor_id,conversation_id,history_source_id,fixed_selection,request_digest,engine,status,bill_month,as_of_date,min_arrears_days,
loop_role,loop_roles,loop_as_of_date,loop_source_month,loop_source_as_of,loop_source_days,
loop_model_calls,loop_failure,loop_last_unpaid_step,loop_catalog_digest,loop_retry_pinned,
loop_failed_month,loop_failed_as_of,loop_failed_days,
 loop_clarify_field,loop_clarify_period,loop_clarify_days,loop_active_tool_no,loop_active_tool_id,
 loop_native_tools,stream_revision,loop_model_id,loop_summary_deployment,
(loop_retry_cipher IS NOT NULL AND created_at>statement_timestamp()-interval '24 hours') AS retry_available,
(created_at<=statement_timestamp()-interval '120 seconds') AS overdue
""";
    private static final String VISIBLE =
            " FROM assistant_finance_chat_turn WHERE tenant_id=? AND community_id=? AND actor_id=? "
                    + "AND created_at>=statement_timestamp()-interval '30 days' AND ";
    private static final String VISIBLE_HISTORY =
            """
            FROM assistant_finance_chat_turn t
            JOIN assistant_chat_conversation c USING (tenant_id,community_id,actor_id,conversation_id)
            LEFT JOIN assistant_chat_message question ON (
                (question.tenant_id,question.community_id,question.actor_id,question.conversation_id,question.turn_id)=
                (t.tenant_id,t.community_id,t.actor_id,t.conversation_id,t.turn_id) AND question.role='USER')
            LEFT JOIN assistant_chat_message answer ON (
                (answer.tenant_id,answer.community_id,answer.actor_id,answer.conversation_id,answer.turn_id)=
                (t.tenant_id,t.community_id,t.actor_id,t.conversation_id,t.turn_id) AND answer.role='ASSISTANT')
            WHERE t.tenant_id=:tenant AND t.community_id=:community AND t.actor_id=:actor
              AND t.engine='LOOP' AND t.conversation_id IS NOT NULL
              AND coalesce(t.loop_roles,ARRAY[t.loop_role]) <@ string_to_array(:rolesCsv,',')
              AND t.loop_catalog_digest IN (:catalogs)
              AND t.created_at>statement_timestamp()-interval '30 days'
              AND c.deleted_at IS NULL AND c.created_at>statement_timestamp()-interval '30 days'
              AND t.status IN ('SUCCEEDED','FAILED','CLARIFY','CANCELLED')
              AND (question.content IS NOT NULL OR answer.content IS NOT NULL
                   OR t.display_question IS NOT NULL OR t.display_content IS NOT NULL)
              AND EXISTS (
                  SELECT 1 FROM assistant_finance_chat_turn anchor
                  WHERE anchor.turn_id=t.conversation_id AND anchor.conversation_id=anchor.turn_id
                    AND anchor.tenant_id=t.tenant_id AND anchor.community_id=t.community_id
                    AND anchor.actor_id=t.actor_id AND anchor.engine='LOOP'
                    AND anchor.mode='ASK' AND anchor.source_turn_id IS NULL
                    AND coalesce(anchor.loop_roles,ARRAY[anchor.loop_role]) <@ string_to_array(:rolesCsv,',')
                    AND anchor.loop_catalog_digest IN (:catalogs)
                    AND anchor.created_at>statement_timestamp()-interval '30 days'
              )
            """;

    record Row(
            UUID id,
            String digest,
            String engine,
            String status,
            FinanceChatService.Filters filters,
            String role,
            List<String> roles,
            LocalDate asOf,
            FinanceChatService.Filters source,
            int modelCalls,
            String failure,
            Integer unpaidStep,
            String catalogDigest,
            boolean retryAvailable,
            boolean overdue,
            FinanceChatService.Filters failedFilters,
            boolean pinnedRetry,
            TenantContext owner,
            UUID conversation,
            UUID historySource,
            boolean fixed,
            String clarificationField,
            LocalDate clarificationPeriod,
            Integer clarificationDays,
            ActiveTool activeTool,
            boolean nativeTools,
            long streamRevision,
            String modelId,
            String summaryDeployment) {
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
    private final NamedParameterJdbcTemplate named;

    LoopTurnStore(JdbcTemplate db) {
        this.db = db;
        this.named = new NamedParameterJdbcTemplate(db);
    }

    void rememberHistoryContext(UUID turnId, List<UUID> ids, String digest, String traceDigest) {
        int updated = db.update(
                """
                UPDATE assistant_finance_chat_turn
                   SET context_source_ids=string_to_array(?, ',')::uuid[],context_digest=?,context_trace_digest=?
                 WHERE turn_id=? AND status='SUBMITTED' AND context_digest IS NULL
                """,
                String.join(",", ids.stream().map(UUID::toString).toList()), digest, traceDigest, turnId);
        if (updated != 1) throw new IllegalStateException("Could not bind history context");
    }

    record ContextSources(List<UUID> ids, String digest) {}

    ContextSources boundContext(UUID turnId) {
        return db.queryForObject("""
                SELECT array_to_string(context_source_ids,','),context_digest FROM assistant_finance_chat_turn
                 WHERE turn_id=?
                """, (rs, n) -> new ContextSources(ids(rs.getString(1)), rs.getString(2)), turnId);
    }

    private static List<UUID> ids(String csv) {
        return csv == null || csv.isEmpty() ? List.of()
                : java.util.Arrays.stream(csv.split(",")).map(UUID::fromString).toList();
    }

    record SavedSummary(List<UUID> ids, String digest, String json) {}

    SavedSummary summary(TenantContext scope, UUID conversation) {
        return db.query("""
                SELECT array_to_string(source_ids,','),source_digest,projection::text
                FROM assistant_chat_summary
                 WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                   AND expires_at>statement_timestamp()
                """, (rs, n) -> new SavedSummary(ids(rs.getString(1)), rs.getString(2), rs.getString(3)),
                scope.tenantId(), scope.communityId(), scope.operatorId(), conversation)
                .stream().findFirst().orElse(null);
    }

    boolean summaryEligible(TenantContext scope, UUID conversation, List<String> roles, String catalog) {
        return Boolean.TRUE.equals(named.queryForObject("""
                SELECT count(*)>6 OR coalesce(sum(CASE WHEN t.status='SUCCEEDED' AND EXISTS (
                  SELECT 1 FROM assistant_chat_step s
                   WHERE (s.tenant_id,s.community_id,s.actor_id,s.turn_id)=(t.tenant_id,t.community_id,t.actor_id,t.turn_id)
                     AND s.step_no=t.loop_last_unpaid_step AND s.tool_id='fin.bills.unpaid_query' AND s.status='OK')
                  THEN length(t.model_projection::text) END),0)>4000
                """ + VISIBLE_HISTORY + " AND t.conversation_id=:conversation",
                historyScope(scope, roles, List.of(catalog)).addValue("conversation", conversation), Boolean.class));
    }

    void rememberSummary(TenantContext scope, UUID conversation, List<UUID> sources, String digest, String json) {
        var params = new MapSqlParameterSource("tenant", scope.tenantId())
                .addValue("community", scope.communityId()).addValue("actor", scope.operatorId())
                .addValue("conversation", conversation).addValue("sources", sources).addValue("count", sources.size())
                .addValue("csv", String.join(",", sources.stream().map(UUID::toString).toList()))
                .addValue("digest", digest).addValue("projection", json);
        named.update("""
                INSERT INTO assistant_chat_summary(tenant_id,community_id,actor_id,conversation_id,
                    source_ids,source_digest,projection,expires_at)
                SELECT c.tenant_id,c.community_id,c.actor_id,c.conversation_id,
                       string_to_array(:csv,',')::uuid[],:digest,CAST(:projection AS jsonb),
                       least(c.created_at,min(t.created_at))+interval '30 days'
                FROM assistant_chat_conversation c JOIN assistant_finance_chat_turn t
                  USING (tenant_id,community_id,actor_id,conversation_id)
                WHERE c.tenant_id=:tenant AND c.community_id=:community AND c.actor_id=:actor
                  AND c.conversation_id=:conversation AND c.deleted_at IS NULL
                  AND c.created_at>statement_timestamp()-interval '30 days'
                  AND t.turn_id IN (:sources) AND t.created_at>statement_timestamp()-interval '30 days'
                GROUP BY c.tenant_id,c.community_id,c.actor_id,c.conversation_id,c.created_at
                HAVING count(*)=:count
                ON CONFLICT(tenant_id,community_id,actor_id,conversation_id) DO UPDATE
                   SET source_ids=excluded.source_ids,source_digest=excluded.source_digest,
                       projection=excluded.projection,expires_at=excluded.expires_at
                """, params);
    }

    List<FinanceChatService.RecentConversation> recentConversations(
            TenantContext scope, List<String> roles, List<String> catalogs, FinanceChatPage page) {
        var params = historyScope(scope, roles, catalogs).addValue("limit", page.limit() + 1);
        String boundary = "";
        if (page.before() != null) {
            params.addValue("beforeAt", page.before().sqlTime()).addValue("beforeId", page.before().id());
            boundary = " HAVING (max(t.created_at),t.conversation_id)<(:beforeAt,:beforeId)";
        }
        return named.query(
                """
                SELECT t.conversation_id,max(t.created_at) AS last_at,
                  coalesce(c.title,'工作对话 · ' || to_char(c.created_at AT TIME ZONE 'Asia/Shanghai','YYYY-MM-DD')) AS title
                """
                        + VISIBLE_HISTORY
                        + "GROUP BY t.conversation_id,c.title,c.created_at" + boundary
                        + " ORDER BY last_at DESC,t.conversation_id DESC LIMIT :limit",
                params,
                (r, n) -> new FinanceChatService.RecentConversation(
                        r.getObject("conversation_id", UUID.class),
                        r.getObject("last_at", OffsetDateTime.class).toInstant(),
                        r.getString("title")));
    }

    List<FinanceChatService.SavedTurn> recentTurns(
            TenantContext scope, List<String> roles, List<String> catalogs, UUID conversationId, FinanceChatPage page) {
        var params = historyScope(scope, roles, catalogs).addValue("conversation", conversationId)
                .addValue("limit", page.limit() + 1);
        String boundary = "";
        if (page.before() != null) {
            params.addValue("beforeAt", page.before().sqlTime()).addValue("beforeId", page.before().id());
            boundary = " AND (t.created_at,t.turn_id)<(:beforeAt,:beforeId)";
        }
        return named.query(
                """
                SELECT t.turn_id,t.created_at,t.status,
                  coalesce(question.content,t.display_question) AS display_question,
                  coalesce(answer.content,t.display_content) AS display_content
                """
                        + VISIBLE_HISTORY
                        + "AND t.conversation_id=:conversation" + boundary
                        + " ORDER BY t.created_at DESC,t.turn_id DESC LIMIT :limit",
                params,
                (r, n) -> new FinanceChatService.SavedTurn(
                        r.getObject("turn_id", UUID.class),
                        r.getObject("created_at", OffsetDateTime.class).toInstant(),
                        r.getString("status"),
                        r.getString("display_question"),
                        r.getString("display_content")));
    }

    private static MapSqlParameterSource historyScope(
            TenantContext scope, List<String> roles, List<String> catalogs) {
        return new MapSqlParameterSource("tenant", scope.tenantId())
                .addValue("community", scope.communityId())
                .addValue("actor", scope.operatorId())
                .addValue("rolesCsv", String.join(",", roles))
                .addValue("catalogs", catalogs);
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
        Integer activeStep = r.getObject("loop_active_tool_no", Integer.class);
        String role = r.getString("loop_role");
        return new Row(
                r.getObject("turn_id", UUID.class),
                r.getString("request_digest"),
                r.getString("engine"),
                r.getString("status"),
                filters(r, "bill_month", "as_of_date", "min_arrears_days"),
                role,
                roles(r, role),
                r.getObject("loop_as_of_date", LocalDate.class),
                filters(r, "loop_source_month", "loop_source_as_of", "loop_source_days"),
                r.getInt("loop_model_calls"),
                r.getString("loop_failure"),
                r.getObject("loop_last_unpaid_step", Integer.class),
                r.getString("loop_catalog_digest"),
                r.getBoolean("retry_available"),
                r.getBoolean("overdue"),
                filters(r, "loop_failed_month", "loop_failed_as_of", "loop_failed_days"),
                r.getBoolean("loop_retry_pinned"),
                new TenantContext(
                        r.getObject("tenant_id", UUID.class),
                        r.getObject("community_id", UUID.class),
                        r.getObject("actor_id", UUID.class)),
                r.getObject("conversation_id", UUID.class),
                r.getObject("history_source_id", UUID.class),
                r.getBoolean("fixed_selection"),
                r.getString("loop_clarify_field"),
                r.getObject("loop_clarify_period", LocalDate.class),
                r.getObject("loop_clarify_days", Integer.class),
                activeStep == null ? null : new ActiveTool(activeStep, r.getString("loop_active_tool_id")),
                r.getBoolean("loop_native_tools"),
                r.getLong("stream_revision"),
                r.getString("loop_model_id"),
                r.getString("loop_summary_deployment"));
    }

    private static List<String> roles(ResultSet r, String role) throws SQLException {
        java.sql.Array array = r.getArray("loop_roles");
        if (array == null) return role == null ? List.of() : List.of(role);
        return List.of((String[]) array.getArray());
    }

    boolean reserve(
            UUID id,
            TenantContext s,
            UUID key,
            FinanceChatCommand c,
            QueryLoopBinding b,
            String role,
            List<String> roles,
            String cat,
            LocalDate day,
            FinanceChatService.Filters source,
            boolean pinned,
            byte[] cipher,
            UUID conversation,
            UUID historySource,
            boolean fixed,
            String displayQuestion,
            LocalDate clarificationPeriod,
            Integer clarificationDays,
            boolean nativeTools) {
        boolean inserted = db.update(
                        """
INSERT INTO assistant_finance_chat_turn(turn_id,tenant_id,community_id,actor_id,request_key,request_digest,
mode,source_turn_id,engine,status,loop_role,loop_roles,loop_model_id,loop_model_revision,loop_deployment,loop_catalog_digest,
loop_as_of_date,loop_source_month,loop_source_as_of,loop_source_days,loop_retry_pinned,loop_retry_cipher,
 conversation_id,history_source_id,fixed_selection,is_clarification_reply,loop_clarify_period,loop_clarify_days,loop_native_tools)
 VALUES (?,?,?,?,?,?,?,?,'LOOP','SUBMITTED',?,string_to_array(?,','),?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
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
                        String.join(",", roles),
                        b.modelId(),
                        b.revision(),
                        b.deployment(),
                        cat,
                        day,
                        source == null ? null : YearMonth.parse(source.period()).atDay(1),
                        source == null ? null : source.asOfDate(),
                        source == null ? null : source.minArrearsDays(),
                        pinned,
                        cipher,
                        conversation,
                        historySource,
                        fixed,
                         c.clarificationAnswer() != null,
                         clarificationPeriod,
                         clarificationDays,
                         nativeTools)
                == 1;
        if (inserted && displayQuestion != null) saveMessage(id, "USER", displayQuestion);
        return inserted;
    }

    Row conversation(TenantContext s, UUID conversation, boolean lock) {
        var rows =
                db.query(
                        "SELECT "
                                + COLUMNS
                                + VISIBLE
                                + "turn_id=? AND turn_id=conversation_id AND engine='LOOP' AND mode='ASK'"
                                + " AND source_turn_id IS NULL"
                                + (lock ? " FOR UPDATE" : ""),
                        LoopTurnStore::row,
                        s.tenantId(),
                        s.communityId(),
                        s.operatorId(),
                        conversation);
        if (rows.isEmpty()) throw missing();
        return rows.get(0);
    }

    boolean rename(TenantContext scope, UUID conversation, String title) {
        return db.update("""
                UPDATE assistant_chat_conversation SET title=?,title_user_set=true
                WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                    AND deleted_at IS NULL AND created_at>statement_timestamp()-interval '30 days'
                """, title, scope.tenantId(), scope.communityId(), scope.operatorId(), conversation) == 1;
    }

    boolean managed(TenantContext scope, UUID conversation) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM assistant_chat_conversation
                 WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                   AND deleted_at IS NULL AND created_at>statement_timestamp()-interval '30 days')
                """, Boolean.class, scope.tenantId(), scope.communityId(), scope.operatorId(), conversation));
    }

    void autoTitle(UUID conversation, String title, String sourceRole, String sourceCatalog) {
        db.update("""
                UPDATE assistant_chat_conversation c SET title=?
                 WHERE c.conversation_id=? AND c.title IS NULL AND NOT c.title_user_set
                   AND c.deleted_at IS NULL AND c.created_at>statement_timestamp()-interval '30 days'
                   AND EXISTS (SELECT 1 FROM assistant_finance_chat_turn anchor
                     WHERE (anchor.tenant_id,anchor.community_id,anchor.actor_id,anchor.turn_id)=
                       (c.tenant_id,c.community_id,c.actor_id,c.conversation_id)
                       AND anchor.loop_role=? AND anchor.loop_catalog_digest=?
                       AND anchor.created_at>statement_timestamp()-interval '30 days')
                """, title, conversation, sourceRole, sourceCatalog);
    }

    boolean deleteConversation(TenantContext scope, UUID id) {
        Object[] key = {scope.tenantId(), scope.communityId(), scope.operatorId(), id};
        if (db.update("""
                UPDATE assistant_chat_conversation SET deleted_at=statement_timestamp(),title=NULL,title_user_set=false
                 WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                   AND deleted_at IS NULL AND created_at>statement_timestamp()-interval '30 days'
                """, key) != 1) return false;
        db.update("""
                DELETE FROM assistant_chat_message
                WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                """, key);
        db.update("""
                DELETE FROM assistant_chat_feedback
                WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                """, key);
        db.update("""
                DELETE FROM assistant_chat_summary
                WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                """, key);
        db.update("""
                UPDATE assistant_finance_chat_turn SET display_question=NULL,display_content=NULL,
                    clarify_options=NULL,loop_clarify_field=NULL,loop_clarify_options=NULL,
                    loop_clarify_period=NULL,loop_clarify_days=NULL,model_projection=NULL,
                    history_source_id=NULL,context_source_ids='{}',context_digest=NULL,context_trace_digest=NULL,fixed_selection=false,
                    source_total=NULL,source_truncated=false,loop_retry_cipher=NULL,loop_retry_pinned=false,
                    loop_source_month=NULL,loop_source_as_of=NULL,loop_source_days=NULL,
                    bill_month=NULL,as_of_date=NULL,min_arrears_days=NULL,loop_last_unpaid_step=NULL,
                    loop_failed_month=NULL,loop_failed_as_of=NULL,loop_failed_days=NULL,loop_failed_unpaid_step=NULL
                WHERE tenant_id=? AND community_id=? AND actor_id=? AND conversation_id=?
                """, key);
        return true;
    }

    UUID activeTurn(TenantContext s, UUID conversation) {
        var rows =
                db.query(
                        "SELECT turn_id"
                                + VISIBLE
                                + "conversation_id=? AND status IN ('SUBMITTED','RUNNING')",
                        (r, n) -> r.getObject(1, UUID.class),
                        s.tenantId(),
                        s.communityId(),
                        s.operatorId(),
                        conversation);
        return rows.isEmpty() ? null : rows.get(0);
    }

    boolean answered(UUID source) {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM assistant_finance_chat_turn"
                                + " WHERE source_turn_id=? AND is_clarification_reply)",
                        Boolean.class,
                        source));
    }

    Projection projection(UUID id, FinanceChatService.Filters effective) {
        return db.queryForObject(
                "SELECT model_projection::text FROM assistant_finance_chat_turn WHERE turn_id=?",
                (r, n) -> Projection.stored(r.getString(1), effective),
                id);
    }

    record Display(String question, String content, List<String> options) {}

    Display display(UUID id) {
        return db.query(
                """
                SELECT coalesce(question.content,t.display_question),coalesce(answer.content,t.display_content),
                       coalesce(t.loop_clarify_options,t.clarify_options)
                FROM assistant_finance_chat_turn t
                LEFT JOIN assistant_chat_message question ON question.turn_id=t.turn_id AND question.role='USER'
                LEFT JOIN assistant_chat_message answer ON answer.turn_id=t.turn_id AND answer.role='ASSISTANT'
                WHERE t.turn_id=? AND t.created_at>statement_timestamp()-interval '30 days'
                  AND EXISTS (SELECT 1 FROM assistant_finance_chat_turn a
                    WHERE (a.tenant_id,a.community_id,a.actor_id,a.turn_id)=
                          (t.tenant_id,t.community_id,t.actor_id,t.conversation_id)
                      AND a.created_at>statement_timestamp()-interval '30 days')
                """,
                (r, n) ->
                        new Display(
                                r.getString(1),
                                r.getString(2),
                                r.getArray(3) == null
                                        ? null
                                        : List.of((String[]) r.getArray(3).getArray())),
                id).stream().findFirst().orElse(null);
    }

    void saveTerminal(UUID id, String content, String field, List<String> options) {
        if (content != null) saveMessage(id, "ASSISTANT", content);
        if (field == null) return;
        db.update(
                "UPDATE assistant_finance_chat_turn SET loop_clarify_field=?,loop_clarify_options="
                        + "CASE WHEN ?::text IS NULL THEN NULL ELSE string_to_array(?,',') END WHERE turn_id=?",
                field,
                options == null ? null : "present",
                options == null ? null : String.join(",", options),
                id);
    }

    private void saveMessage(UUID id, String role, String content) {
        db.update(
                """
                INSERT INTO assistant_chat_conversation(tenant_id,community_id,actor_id,conversation_id,created_at)
                SELECT a.tenant_id,a.community_id,a.actor_id,a.turn_id,a.created_at
                FROM assistant_finance_chat_turn t JOIN assistant_finance_chat_turn a
                  ON (a.tenant_id,a.community_id,a.actor_id,a.turn_id)=(t.tenant_id,t.community_id,t.actor_id,t.conversation_id)
                WHERE t.turn_id=? AND a.conversation_id=a.turn_id AND a.engine='LOOP'
                  AND a.mode='ASK' AND a.source_turn_id IS NULL
                  AND a.created_at>statement_timestamp()-interval '30 days'
                ON CONFLICT DO NOTHING
                """,
                id);
        db.update(
                """
                INSERT INTO assistant_chat_message(tenant_id,community_id,actor_id,conversation_id,turn_id,role,content,created_at)
                SELECT t.tenant_id,t.community_id,t.actor_id,t.conversation_id,t.turn_id,?,?,t.created_at
                FROM assistant_finance_chat_turn t
                JOIN assistant_chat_conversation c USING (tenant_id,community_id,actor_id,conversation_id)
                WHERE t.turn_id=? AND c.deleted_at IS NULL AND c.created_at>statement_timestamp()-interval '30 days'
                ON CONFLICT DO NOTHING
                """,
                role,
                content,
                id);
    }

    byte[] retryBytes(UUID id) {
        return db.queryForObject(
                "SELECT loop_retry_cipher FROM assistant_finance_chat_turn WHERE turn_id=? AND"
                        + " created_at>statement_timestamp()-interval '24 hours'",
                byte[].class,
                id);
    }

    boolean pin(UUID id, String fingerprint, String summaryDeployment) {
        return db.update(
                        """
UPDATE assistant_finance_chat_turn SET loop_deployment=?,loop_summary_deployment=?
WHERE turn_id=? AND status='SUBMITTED' AND engine='LOOP' AND (loop_deployment IS NULL OR loop_deployment=?)
AND created_at>statement_timestamp()-interval '120 seconds'
""",
                        fingerprint,
                        summaryDeployment,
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

    void advanceRunning(UUID id, int calls, int steps, ActiveTool active) {
        db.update(
                """
                UPDATE assistant_finance_chat_turn SET status='RUNNING',loop_model_calls=?,
                    loop_progress_step_count=?,loop_active_tool_no=?,loop_active_tool_id=?
                WHERE turn_id=? AND status IN ('SUBMITTED','RUNNING')
                """,
                calls,
                steps,
                active == null ? null : active.stepNo(),
                active == null ? null : active.toolId(),
                id);
    }

    boolean complete(UUID id, String status, String code, int n, int calls) {
        return db.update(
                        """
UPDATE assistant_finance_chat_turn SET status=?,loop_failure=?,final_step_count=?,loop_model_calls=greatest(loop_model_calls,?),
       loop_retry_cipher=CASE WHEN ? IN ('SUCCEEDED','CLARIFY','CANCELLED') THEN NULL ELSE loop_retry_cipher END,
       loop_active_tool_no=NULL,loop_active_tool_id=NULL,loop_progress_step_count=greatest(loop_progress_step_count,?),
       loop_clarify_period=CASE WHEN ?='CLARIFY' THEN loop_clarify_period END,
       loop_clarify_days=CASE WHEN ?='CLARIFY' THEN loop_clarify_days END
 WHERE turn_id=? AND engine='LOOP' AND status IN ('SUBMITTED','RUNNING')
""",
                        status,
                        code,
                        n,
                        calls,
                        status,
                        n,
                        status,
                        status,
                        id)
                == 1;
    }

    List<Step> steps(UUID id) {
        return db.query(
                """
SELECT step_no,tool_id,args_digest,status,duration_ms,prompt_version,started_offset_ms
FROM assistant_chat_step WHERE turn_id=? ORDER BY step_no
""",
                (r, n) ->
                        new Step(
                                r.getInt(1),
                                r.getString(2),
                                r.getString(3),
                                r.getString(4),
                                r.getInt(5),
                                r.getString(6),
                                r.getObject(7, Integer.class)),
                id);
    }

    void append(TenantContext s, UUID id, Step st) {
        db.update(
                """
INSERT INTO assistant_chat_step(tenant_id,community_id,actor_id,turn_id,step_no,tool_id,args_digest,status,
    duration_ms,prompt_version,started_offset_ms)
VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(turn_id,step_no) DO NOTHING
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
                st.promptVersion(),
                st.startedOffsetMs());
    }

    void appendModelCalls(TenantContext scope, UUID id, List<ModelCall> calls) {
        db.batchUpdate(
                """
                INSERT INTO assistant_chat_model_call(tenant_id,community_id,actor_id,turn_id,
                    call_no,step_no,model_id,prompt_version,input_tokens,output_tokens,latency_ms,
                    finish_reason,decision_kind,invalid_output,started_offset_ms,purpose,estimated_cost_micros_cny)
                SELECT tenant_id,community_id,actor_id,turn_id,?,?,?,?,?,?,?,?,?,?,?,?,?
                FROM assistant_finance_chat_turn
                WHERE tenant_id=? AND community_id=? AND actor_id=? AND turn_id=?
                  AND ((?='QUERY' AND loop_model_id=?) OR
                       (?='SUMMARY' AND loop_summary_deployment IS NOT NULL))
                  AND loop_model_calls>=? AND created_at>statement_timestamp()-interval '30 days'
                ON CONFLICT DO NOTHING
                """,
                calls.stream()
                        .map(call -> new Object[] {
                            call.callNo(), call.stepNo(), call.modelId(), call.promptVersion(),
                            call.inputTokens(), call.outputTokens(), call.latencyMs(), call.finishReason(),
                            call.decisionKind(), call.invalidOutput(), call.startedOffsetMs(), queryPurpose(call),
                            call.estimatedCostMicrosCny(),
                            scope.tenantId(), scope.communityId(), scope.operatorId(), id,
                            queryPurpose(call), call.modelId(), queryPurpose(call), call.callNo()
                        })
                        .toList());
    }

    private static String queryPurpose(ModelCall call) {
        return call.purpose() == null ? "QUERY" : call.purpose();
    }

    List<ModelCall> modelCalls(UUID turnId) {
        return db.query("""
                SELECT call_no,step_no,model_id,prompt_version,input_tokens,output_tokens,latency_ms,
                       finish_reason,decision_kind,invalid_output,started_offset_ms,nullif(purpose,'QUERY'),
                       estimated_cost_micros_cny
                FROM assistant_chat_model_call WHERE turn_id=? ORDER BY call_no
                """, (rs, n) -> new ModelCall(rs.getInt(1), rs.getObject(2, Integer.class), rs.getString(3),
                        rs.getString(4), rs.getObject(5, Integer.class), rs.getObject(6, Integer.class),
                        rs.getInt(7), rs.getString(8), rs.getString(9), rs.getBoolean(10),
                        rs.getObject(11, Integer.class), rs.getString(12), rs.getObject(13, Long.class)), turnId);
    }

    void saveFeedback(Row row, String prompt, FinanceChatService.Feedback feedback) {
        var scope = row.owner();
        db.update("""
                INSERT INTO assistant_chat_feedback(tenant_id,community_id,actor_id,turn_id,conversation_id,
                    model_id,prompt_version,helpful,reason)
                VALUES(?,?,?,?,?,?,?,?,?)
                ON CONFLICT(tenant_id,community_id,actor_id,turn_id)
                DO UPDATE SET helpful=excluded.helpful,reason=excluded.reason,updated_at=statement_timestamp()
                """, scope.tenantId(), scope.communityId(), scope.operatorId(), row.id(), row.conversation(),
                row.modelId(), prompt, feedback.helpful(), feedback.reason());
    }

    FinanceChatService.Feedback feedback(UUID turnId) {
        return db.query("""
                SELECT helpful,reason FROM assistant_chat_feedback WHERE turn_id=?
                """, (rs, n) -> new FinanceChatService.Feedback(rs.getBoolean(1), rs.getString(2)),
                turnId).stream().findFirst().orElse(null);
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
        if (c.sessionful()) {
            // Prefix before the UUID keeps existing T04 digests and all legacy questions disjoint.
            content =
                    "conversation/"
                            + c.start()
                            + "/"
                            + c.conversation()
                            + "/"
                            + (c.clarificationAnswer() == null
                                    ? "question/"
                                    : "reply/" + c.clarificationAnswer() + "/")
                            + content;
        }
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
