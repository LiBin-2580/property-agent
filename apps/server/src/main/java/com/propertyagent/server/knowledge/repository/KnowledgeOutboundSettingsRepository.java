package com.propertyagent.server.knowledge.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 小区级知识外发安全开关仓库（JdbcTemplate，显式双域 GUC，FORCE RLS）。 */
@Repository
public class KnowledgeOutboundSettingsRepository {

    private static final String COLUMNS =
            "curation_outbound_enabled, internal_wiki_outbound_enabled, version, updated_at";

    private static final RowMapper<Settings> ROW_MAPPER =
            KnowledgeOutboundSettingsRepository::map;

    private final JdbcTemplate jdbc;

    public KnowledgeOutboundSettingsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Settings> find(UUID tenantId, UUID communityId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_outbound_setting "
                        + "WHERE tenant_id = ? AND community_id = ?", ROW_MAPPER, tenantId, communityId)
                .stream().findFirst();
    }

    public int update(UUID tenantId, UUID communityId, long expectedVersion,
                      boolean curationOutboundEnabled, boolean internalWikiOutboundEnabled,
                      UUID updatedBy) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = ?, "
                        + "internal_wiki_outbound_enabled = ?, version = version + 1, updated_by = ?, "
                        + "updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND community_id = ? AND version = ?",
                curationOutboundEnabled, internalWikiOutboundEnabled, updatedBy,
                tenantId, communityId, expectedVersion);
    }

    public int insert(UUID tenantId, UUID communityId, boolean curationOutboundEnabled,
                              boolean internalWikiOutboundEnabled, UUID updatedBy) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("INSERT INTO knowledge_outbound_setting "
                        + "(tenant_id, community_id, curation_outbound_enabled, "
                        + "internal_wiki_outbound_enabled, version, updated_by, updated_at) "
                        + "VALUES (?, ?, ?, ?, 1, ?, clock_timestamp()) "
                        + "ON CONFLICT (tenant_id, community_id) DO NOTHING",
                tenantId, communityId, curationOutboundEnabled, internalWikiOutboundEnabled, updatedBy);
    }

    private static Settings map(ResultSet rs, int rowNum) throws SQLException {
        Timestamp updatedAt = rs.getTimestamp("updated_at");
        return new Settings(rs.getBoolean("curation_outbound_enabled"),
                rs.getBoolean("internal_wiki_outbound_enabled"), rs.getLong("version"),
                updatedAt == null ? null : updatedAt.toInstant());
    }

    public record Settings(boolean curationOutboundEnabled, boolean internalWikiOutboundEnabled,
                           long version, Instant updatedAt) { }
}
