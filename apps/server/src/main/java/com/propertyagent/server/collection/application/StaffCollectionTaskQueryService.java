package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.StaffCollectionTaskQuery;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class StaffCollectionTaskQueryService implements StaffCollectionTaskQuery {
    private final NamedParameterJdbcTemplate jdbc;

    public StaffCollectionTaskQueryService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Matches list(List<UUID> billIds, String status) {
        TenantContext ctx = Objects.requireNonNull(TenantContext.current(), "Missing tool scope");
        if (billIds != null && billIds.isEmpty()) return new Matches(0, List.of());
        var params =
                new MapSqlParameterSource("tenant", ctx.tenantId())
                        .addValue("community", ctx.communityId());
        String where = " FROM collection_task WHERE tenant_id=:tenant AND community_id=:community";
        if (status != null) {
            where += " AND status=:status";
            params.addValue("status", status);
        }
        if (billIds != null) {
            where += " AND bill_id IN (:ids)";
            params.addValue("ids", billIds);
        }
        long total =
                Objects.requireNonNull(
                        jdbc.queryForObject("SELECT count(*)" + where, params, Long.class));
        var rows =
                jdbc.query(
                        "SELECT bill_id,status,current_stage,next_action_at"
                                + where
                                + " ORDER BY created_at DESC,id LIMIT 20",
                        params,
                        (r, i) -> {
                            var next = r.getTimestamp(4);
                            return new Task(
                                    r.getObject(1, UUID.class),
                                    r.getString(2),
                                    r.getInt(3),
                                    next == null ? null : next.toInstant());
                        });
        return new Matches(total, rows);
    }
}
