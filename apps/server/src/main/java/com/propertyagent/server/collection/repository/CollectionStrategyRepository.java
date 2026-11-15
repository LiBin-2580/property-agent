package com.propertyagent.server.collection.repository;

import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 催缴策略配置仓储（15.c/29，V36 collection_strategy）。
 *
 * <p>community 级单行配置（uq_collection_strategy_community）；
 * 所有 SQL 显式带 tenant_id/community_id 并在当前事务设置 RLS 上下文。</p>
 */
@Repository
public class CollectionStrategyRepository {

    private final JdbcTemplate jdbc;

    public CollectionStrategyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void configureScope(TenantContext ctx) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                ctx.tenantId().toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                ctx.communityId().toString());
    }

    public Optional<StrategyRow> find(UUID tenantId, UUID communityId) {
        return jdbc.query("SELECT * FROM collection_strategy WHERE tenant_id=? AND community_id=? LIMIT 1",
                CollectionStrategyRepository::map, tenantId, communityId).stream().findFirst();
    }

    public void insert(StrategyRow row) {
        jdbc.update("""
                INSERT INTO collection_strategy
                  (id, tenant_id, community_id, nodes, version, created_by, created_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
                """, row.id(), row.tenantId(), row.communityId(), row.nodesJson(), row.version(),
                row.createdBy(), timestamp(row.createdAt()), row.updatedBy(), timestamp(row.updatedAt()));
    }

    public int update(StrategyRow row) {
        return jdbc.update("""
                UPDATE collection_strategy
                   SET nodes=?::jsonb, updated_by=?, updated_at=?, version=version+1
                 WHERE tenant_id=? AND community_id=? AND version=?
                """, row.nodesJson(), row.updatedBy(), timestamp(row.updatedAt()),
                row.tenantId(), row.communityId(), row.version());
    }

    private static StrategyRow map(ResultSet rs, int rowNum) throws SQLException {
        return new StrategyRow(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class), rs.getString("nodes"), rs.getLong("version"),
                rs.getObject("created_by", UUID.class), instant(rs, "created_at"),
                rs.getObject("updated_by", UUID.class), instant(rs, "updated_at"));
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public record StrategyRow(UUID id, UUID tenantId, UUID communityId, String nodesJson, long version,
                              UUID createdBy, Instant createdAt, UUID updatedBy, Instant updatedAt) { }
}
