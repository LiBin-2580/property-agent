package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskBrief;
import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskExportRow;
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

    /**
     * 28 催缴数据导出：单条有界查询（LIMIT 10001）一次物化完整匹配集，
     * 与列表查询共用可信双域与 FORCE RLS。owner_contact/owner_account 为 LEFT JOIN
     * （任务可能无绑定业主）；提醒计数按可信双域聚合。手机号在本方法内脱敏，
     * 未脱敏手机号不进入应用层。导出列仅限 FR-COL-015 白名单。
     */
    public List<CollectionTaskExportRow> exportRows(TenantContext ctx, String status, Integer stage,
                                                    Instant createdFrom, Instant createdUntil) {
        configureScope(ctx);

        StringBuilder fromWhere = new StringBuilder("""
                 FROM collection_task t
                 JOIN bill b ON b.id=t.bill_id
                   AND b.tenant_id=t.tenant_id AND b.community_id=t.community_id
                 JOIN property_unit u ON u.id=t.unit_id
                   AND u.tenant_id=t.tenant_id AND u.community_id=t.community_id
                 LEFT JOIN owner_account oa ON oa.id=t.owner_account_id
                   AND oa.tenant_id=t.tenant_id AND oa.community_id=t.community_id
                 LEFT JOIN owner_contact oc ON oc.id=oa.contact_id
                   AND oc.tenant_id=oa.tenant_id AND oc.community_id=oa.community_id
                 LEFT JOIN (
                     SELECT collection_task_id AS task_id,
                            count(*) FILTER (WHERE status = 'SENT') AS sent_count,
                            count(*) FILTER (WHERE status = 'FAILED') AS failed_count,
                            count(*) FILTER (WHERE status = 'RETRY') AS retry_count,
                            count(*) FILTER (WHERE status = 'SKIPPED') AS skipped_count,
                            count(*) FILTER (WHERE status IN ('PENDING', 'SENDING', 'DRAFT_LETTER')) AS pending_count
                     FROM collection_reminder
                     WHERE tenant_id = :tenantId AND community_id = :communityId
                     GROUP BY collection_task_id
                 ) r ON r.task_id = t.id
                WHERE t.tenant_id=:tenantId AND t.community_id=:communityId
                  AND t.status=:status
                """);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tenantId", ctx.tenantId())
                .addValue("communityId", ctx.communityId())
                .addValue("status", status);
        if (stage != null) {
            fromWhere.append(" AND t.current_stage=:stage");
            params.addValue("stage", stage);
        }
        fromWhere.append(" AND t.created_at>=:createdFrom AND t.created_at<:createdUntil");
        params.addValue("createdFrom", java.sql.Timestamp.from(createdFrom));
        params.addValue("createdUntil", java.sql.Timestamp.from(createdUntil));

        return namedJdbc.query("""
                SELECT t.id, b.no AS bill_no, b.fee_type, u.name AS unit_name,
                       oc.name AS owner_name, oa.phone AS owner_phone_raw,
                       t.status, t.source, t.paused_reason, t.current_stage,
                       b.unpaid_amount, b.due_date,
                       r.sent_count, r.failed_count, r.retry_count, r.skipped_count, r.pending_count,
                       t.created_at
                """ + fromWhere + " ORDER BY t.created_at DESC, t.id DESC LIMIT 10001",
                params, (rs, n) -> new CollectionTaskExportRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("bill_no"),
                        rs.getString("fee_type"),
                        rs.getString("unit_name"),
                        rs.getString("owner_name"),
                        maskPhone(rs.getString("owner_phone_raw")),
                        rs.getString("status"),
                        rs.getString("source"),
                        rs.getString("paused_reason"),
                        (Integer) rs.getObject("current_stage"),
                        rs.getBigDecimal("unpaid_amount") == null
                                ? null : rs.getBigDecimal("unpaid_amount").toPlainString(),
                        rs.getDate("due_date") == null ? null : rs.getDate("due_date").toLocalDate(),
                        rs.getLong("sent_count"),
                        rs.getLong("failed_count"),
                        rs.getLong("retry_count"),
                        rs.getLong("skipped_count"),
                        rs.getLong("pending_count"),
                        rs.getTimestamp("created_at").toInstant()));
    }

    /**
     * 业主手机号脱敏（FR-COL-015）：标准 11 位号码保留前 3 位与后 4 位，中间以四个星号代替；
     * 更短号码不足以安全保留首尾，整体置为四星占位；空值输出空串。公开为纯函数以便直接单测；
     * 仅应在导出行映射内调用，未脱敏手机号不得离开本仓储。
     */
    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return "";
        }
        String trimmed = phone.strip();
        if (trimmed.length() < 11) {
            return "****";
        }
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
    }
}
