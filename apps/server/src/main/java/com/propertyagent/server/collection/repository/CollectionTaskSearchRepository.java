package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskBrief;
import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskPage;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 催缴任务的组合只读查询；列表和总数共用谓词及可信双域。
 */
@Repository
public class CollectionTaskSearchRepository {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public CollectionTaskSearchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public CollectionTaskPage search(TenantContext ctx, String status, UUID unitId,
                                     Instant createdFrom, Instant createdUntil, String keyword,
                                     long offset, int limit) {
        configureScope(ctx);

        StringBuilder fromWhere = new StringBuilder("""
                 FROM collection_task t
                 JOIN bill b ON b.id=t.bill_id
                   AND b.tenant_id=t.tenant_id AND b.community_id=t.community_id
                 JOIN property_unit u ON u.id=t.unit_id
                   AND u.tenant_id=t.tenant_id AND u.community_id=t.community_id
                WHERE t.tenant_id=:tenantId AND t.community_id=:communityId
                  AND t.status=:status
                """);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", ctx.tenantId())
                .addValue("communityId", ctx.communityId())
                .addValue("status", status);
        if (unitId != null) {
            fromWhere.append(" AND t.unit_id=:unitId");
            params.addValue("unitId", unitId);
        }
        if (createdFrom != null) {
            fromWhere.append(" AND t.created_at>=:createdFrom");
            params.addValue("createdFrom", java.sql.Timestamp.from(createdFrom));
        }
        if (createdUntil != null) {
            fromWhere.append(" AND t.created_at<:createdUntil");
            params.addValue("createdUntil", java.sql.Timestamp.from(createdUntil));
        }
        if (keyword != null) {
            fromWhere.append(" AND (b.no ILIKE :keyword ESCAPE '!' OR u.name ILIKE :keyword ESCAPE '!')");
            params.addValue("keyword", "%" + keyword.replace("!", "!!")
                    .replace("%", "!%").replace("_", "!_") + "%");
        }

        Long total = namedJdbc.queryForObject("SELECT count(*)" + fromWhere, params, Long.class);
        params.addValue("limit", limit).addValue("offset", offset);
        List<CollectionTaskBrief> items = namedJdbc.query("""
                SELECT t.id, t.bill_id, b.no AS bill_no, u.name AS unit_name,
                       t.status, t.source, t.paused_reason, t.next_action_at, t.created_at, t.version
                """ + fromWhere + " ORDER BY t.created_at DESC, t.id DESC LIMIT :limit OFFSET :offset",
                params, (rs, n) -> new CollectionTaskBrief(
                        rs.getObject("id", UUID.class),
                        rs.getObject("bill_id", UUID.class),
                        rs.getString("bill_no"),
                        rs.getString("unit_name"),
                        null,
                        rs.getString("status"),
                        rs.getString("source"),
                        rs.getString("paused_reason"),
                        rs.getTimestamp("next_action_at") == null
                                ? null : rs.getTimestamp("next_action_at").toInstant(),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getLong("version")));
        return new CollectionTaskPage(offset, limit, total == null ? 0 : total, items);
    }

    public void configureScope(TenantContext ctx) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                ctx.tenantId().toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                ctx.communityId().toString());
    }
}
