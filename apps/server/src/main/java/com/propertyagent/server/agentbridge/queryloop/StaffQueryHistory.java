package com.propertyagent.server.agentbridge.queryloop;

import com.propertyagent.server.agentbridge.financechat.FinanceChatService.Filters;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.ConversationContext;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.Projection;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.TraceHint;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;

/** Reads and revalidates the exact saved sources admitted for a model turn. */
public final class StaffQueryHistory {
    private StaffQueryHistory() {}

    private record Source(UUID id, Instant createdAt, Projection projection) {}

    public record Window(ConversationContext context, List<UUID> ids) {}

    private static final String VISIBLE_PROJECTIONS =
            """
            FROM assistant_finance_chat_turn t
            JOIN assistant_chat_step step ON step.turn_id=t.turn_id AND step.step_no=t.loop_last_unpaid_step
              AND step.tenant_id=t.tenant_id AND step.community_id=t.community_id AND step.actor_id=t.actor_id
            WHERE t.tenant_id=:tenant AND t.community_id=:community AND t.actor_id=:actor
              AND t.conversation_id=:conversation AND t.engine='LOOP' AND t.status='SUCCEEDED'
              AND t.created_at>statement_timestamp()-interval '30 days'
              AND t.loop_catalog_digest=:catalog
              AND coalesce(t.loop_roles,ARRAY[t.loop_role]) <@ string_to_array(:rolesCsv,',')
              AND t.model_projection IS NOT NULL
              AND step.tool_id='fin.bills.unpaid_query' AND step.status='OK'
            """;

    public static boolean anchorVisible(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles, String catalog) {
        if (roles.isEmpty()) return false;
        return Boolean.TRUE.equals(new NamedParameterJdbcTemplate(db).queryForObject(
                """
                SELECT EXISTS(SELECT 1 FROM assistant_finance_chat_turn
                  WHERE tenant_id=:tenant AND community_id=:community AND actor_id=:actor
                    AND turn_id=:conversation AND conversation_id=:conversation AND mode='ASK'
                    AND source_turn_id IS NULL AND engine='LOOP' AND loop_catalog_digest=:catalog
                  AND coalesce(loop_roles,ARRAY[loop_role]) <@ string_to_array(:rolesCsv,',')
                  AND created_at>statement_timestamp()-interval '30 days'
                  AND NOT EXISTS (SELECT 1 FROM assistant_chat_conversation c
                    WHERE c.tenant_id=:tenant AND c.community_id=:community AND c.actor_id=:actor
                      AND c.conversation_id=:conversation AND c.deleted_at IS NOT NULL))
                """, parameters(scope, conversation, roles, catalog), Boolean.class));
    }

    public static boolean anchorReadable(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles, List<String> catalogs) {
        if (roles.isEmpty() || catalogs == null || catalogs.isEmpty()) return false;
        var params = parameters(scope, conversation, roles, null).addValue("catalogs", catalogs);
        return Boolean.TRUE.equals(new NamedParameterJdbcTemplate(db).queryForObject(
                """
                SELECT EXISTS(SELECT 1 FROM assistant_finance_chat_turn
                  WHERE tenant_id=:tenant AND community_id=:community AND actor_id=:actor
                    AND turn_id=:conversation AND conversation_id=:conversation AND mode='ASK'
                    AND source_turn_id IS NULL AND engine='LOOP' AND loop_catalog_digest IN (:catalogs)
                  AND coalesce(loop_roles,ARRAY[loop_role]) <@ string_to_array(:rolesCsv,',')
                  AND created_at>statement_timestamp()-interval '30 days'
                  AND NOT EXISTS (SELECT 1 FROM assistant_chat_conversation c
                    WHERE c.tenant_id=:tenant AND c.community_id=:community AND c.actor_id=:actor
                      AND c.conversation_id=:conversation AND c.deleted_at IS NOT NULL))
                """, params, Boolean.class));
    }

    public static Window latest(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles,
            String catalog, UUID selected, boolean fixed) {
        var candidates = read(db, parameters(scope, conversation, roles, catalog).addValue("selected", selected),
                " ORDER BY (t.turn_id=CAST(:selected AS uuid)) DESC NULLS LAST,t.created_at DESC,t.turn_id DESC LIMIT 3");
        return window(candidates, selected, fixed);
    }

    public static Window longWindow(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles,
            String catalog, UUID selected, boolean fixed, List<UUID> cached) {
        var params = parameters(scope, conversation, roles, catalog);
        var latestTwo = read(db, params, " ORDER BY t.created_at DESC,t.turn_id DESC LIMIT 2");
        if (latestTwo.isEmpty()) return null;
        var newestIds = latestTwo.stream().map(Source::id).toList();
        var candidates = new java.util.ArrayList<>(latestTwo);
        if (selected != null && !newestIds.contains(selected)) {
            // An explicitly selected source keeps the whole remaining slot.
            candidates.addAll(read(db, params.addValue("selected", selected), " AND t.turn_id=:selected"));
        } else {
            var older = cached.stream().filter(id -> !newestIds.contains(id)).toList();
            List<Source> retained = older.isEmpty() ? List.of() : read(db, params.addValue("cached", older),
                    " AND t.turn_id IN (:cached) ORDER BY t.created_at,t.turn_id LIMIT 1");
            if (retained.isEmpty()) retained = read(db, params.addValue("latest", newestIds),
                    " AND t.turn_id NOT IN (:latest) ORDER BY t.created_at,t.turn_id LIMIT 1");
            candidates.addAll(retained);
        }
        return window(candidates, selected, fixed);
    }

    public static boolean stillMatches(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles, String catalog,
            UUID selected, boolean fixed, List<UUID> ids, String digest) {
        if (ids.isEmpty()) return digest == null;
        return bound(db, scope, conversation, roles, catalog, selected, fixed, ids, digest) != null;
    }

    public static Window bound(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles, String catalog,
            UUID selected, boolean fixed, List<UUID> ids, String digest) {
        if (ids.isEmpty() || ids.size() > 3 || roles.isEmpty() || digest == null) return null;
        var captured = window(read(db, parameters(scope, conversation, roles, catalog).addValue("ids", ids),
                " AND t.turn_id IN (:ids)"), selected, fixed);
        return captured != null && ids.equals(captured.ids()) && digest.equals(captured.context().digest())
                ? captured : null;
    }

    public static List<TraceHint> traceHints(
            JdbcTemplate db, TenantContext scope, UUID conversation, List<String> roles, StaffToolCatalog catalog,
            List<String> targetRoles, List<UUID> ids) {
        if (ids.isEmpty() || roles.isEmpty() || targetRoles.isEmpty()) return List.of();
        var hints = new NamedParameterJdbcTemplate(db).query("""
                SELECT s.tool_id,s.status,
                       array_to_string(coalesce(t.loop_roles,ARRAY[t.loop_role]),',')
                  FROM assistant_chat_step s
                JOIN assistant_finance_chat_turn t USING (tenant_id,community_id,actor_id,turn_id)
                 WHERE t.tenant_id=:tenant AND t.community_id=:community AND t.actor_id=:actor
                   AND t.conversation_id=:conversation AND t.turn_id IN (:ids)
                   AND t.engine='LOOP' AND t.status='SUCCEEDED' AND t.loop_catalog_digest=:catalog
                   AND coalesce(t.loop_roles,ARRAY[t.loop_role]) <@ string_to_array(:rolesCsv,',')
                   AND t.created_at>statement_timestamp()-interval '30 days'
                 ORDER BY t.created_at DESC,t.turn_id DESC,s.step_no DESC
                """, parameters(scope, conversation, roles, catalog.digest()).addValue("ids", ids),
                (rs, index) -> catalog.permitsAny(parseRoles(rs.getString(3)), rs.getString(1))
                        && catalog.permitsAny(targetRoles, rs.getString(1))
                        ? new TraceHint(rs.getString(1), rs.getString(2)) : null);
        var recent = new java.util.ArrayList<>(hints.stream().filter(Objects::nonNull).limit(6).toList());
        java.util.Collections.reverse(recent);
        return List.copyOf(recent);
    }

    public static String traceDigest(List<TraceHint> hints) {
        if (hints.isEmpty()) return null;
        String content = String.join("\n", hints.stream().map(s -> s.toolId() + ":" + s.status()).toList());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Window window(List<Source> candidates, UUID selected, boolean fixed) {
        if (candidates.isEmpty()) return null;
        var ordered = candidates.stream().sorted(
                Comparator.comparing(Source::createdAt).thenComparing(s -> s.id().toString())).toList();
        int sourceIndex = IntStream.range(0, ordered.size())
                .filter(i -> ordered.get(i).id().equals(selected)).findFirst().orElse(-1);
        if (selected != null && sourceIndex < 0) return null;
        var projections = ordered.stream().map(s -> fixed && Objects.equals(s.id(), selected)
                ? s.projection() : s.projection().filtersOnly()).toList();
        if (fixed && (sourceIndex < 0 || projections.get(sourceIndex).billNos() == null)) return null;
        return new Window(new ConversationContext(projections, sourceIndex < 0 ? null : sourceIndex),
                ordered.stream().map(Source::id).toList());
    }

    private static List<Source> read(JdbcTemplate db, MapSqlParameterSource params, String suffix) {
        return new NamedParameterJdbcTemplate(db)
                .query("SELECT t.turn_id,t.created_at,t.model_projection::text,t.bill_month,t.as_of_date,t.min_arrears_days "
                        + VISIBLE_PROJECTIONS + suffix, params, (rs, index) -> {
                            var filter = new Filters(YearMonth.from(rs.getObject(4, LocalDate.class)).toString(),
                                    "PROPERTY_FEE", rs.getObject(5, LocalDate.class), rs.getObject(6, Integer.class));
                            return new Source(rs.getObject(1, UUID.class),
                                    rs.getObject(2, OffsetDateTime.class).toInstant(),
                                    Projection.stored(rs.getString(3), filter));
                        })
                .stream()
                .filter(source -> source.projection() != null)
                .toList();
    }

    private static MapSqlParameterSource parameters(
            TenantContext scope, UUID conversation, List<String> roles, String catalog) {
        return new MapSqlParameterSource("tenant", scope.tenantId())
                .addValue("community", scope.communityId()).addValue("actor", scope.operatorId())
                .addValue("conversation", conversation)
                .addValue("rolesCsv", String.join(",", roles)).addValue("catalog", catalog);
    }

    private static List<String> parseRoles(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        return java.util.Arrays.stream(csv.split(",")).filter(s -> !s.isBlank()).toList();
    }
}
