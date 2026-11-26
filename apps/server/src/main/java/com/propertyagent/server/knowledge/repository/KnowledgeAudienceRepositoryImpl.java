package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 知识页受众仓库实现（JdbcTemplate，显式双域 GUC 与参数化 SQL）。 */
@Repository
public class KnowledgeAudienceRepositoryImpl implements KnowledgeAudienceRepository {

    private static final String SELECT_RULES = """
            SELECT article_id, audience, allowed_roles FROM knowledge_article_audience
             WHERE tenant_id = ? AND community_id = ?
            """;

    private final JdbcTemplate jdbc;

    public KnowledgeAudienceRepositoryImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<KnowledgeAudienceRule> list(UUID tenantId, UUID communityId, UUID articleId) {
        return listByArticleIds(tenantId, communityId, List.of(articleId))
                .getOrDefault(articleId, List.of());
    }

    @Override
    public Map<UUID, List<KnowledgeAudienceRule>> listByArticleIds(
            UUID tenantId, UUID communityId, Collection<UUID> articleIds) {
        Map<UUID, List<KnowledgeAudienceRule>> result = new LinkedHashMap<>();
        if (articleIds == null || articleIds.isEmpty()) {
            return result;
        }
        activate(tenantId, communityId);
        UUID[] ids = articleIds.toArray(new UUID[0]);
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    SELECT_RULES + " AND article_id = ANY(?) ORDER BY article_id, audience");
            ps.setObject(1, tenantId);
            ps.setObject(2, communityId);
            ps.setArray(3, con.createArrayOf("uuid", ids));
            return ps;
        }, rs -> {
            UUID articleId = rs.getObject("article_id", UUID.class);
            result.computeIfAbsent(articleId, key -> new ArrayList<>()).add(rule(rs));
        });
        return result;
    }

    @Override
    public void replace(UUID tenantId, UUID communityId, UUID articleId,
                        List<KnowledgeAudienceRule> rules) {
        activate(tenantId, communityId);
        jdbc.update("DELETE FROM knowledge_article_audience"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ?",
                tenantId, communityId, articleId);
        if (rules == null || rules.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                        INSERT INTO knowledge_article_audience
                            (tenant_id, community_id, article_id, audience, allowed_roles)
                        VALUES (?, ?, ?, ?, ?::text[])
                        """,
                rules.stream().map(rule -> new Object[]{
                        tenantId, communityId, articleId, rule.audience(),
                        textArrayLiteral(rule.allowedRoles())
                }).toList());
    }

    @Override
    public boolean hasAudience(UUID tenantId, UUID communityId, UUID articleId, String audience) {
        activate(tenantId, communityId);
        Boolean exists = jdbc.queryForObject("SELECT EXISTS ("
                        + "SELECT 1 FROM knowledge_article_audience"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ? AND audience = ?)",
                Boolean.class, tenantId, communityId, articleId, audience);
        return Boolean.TRUE.equals(exists);
    }

    private void activate(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                communityId.toString());
    }

    private static KnowledgeAudienceRule rule(ResultSet rs) throws SQLException {
        Array roles = rs.getArray("allowed_roles");
        String[] values = roles == null ? null : (String[]) roles.getArray();
        return new KnowledgeAudienceRule(rs.getString("audience"),
                values == null ? null : List.of(values));
    }

    /** 角色代码不含逗号/引号，直接构造 PostgreSQL text[] 字面量。 */
    private static String textArrayLiteral(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return "{" + String.join(",", values) + "}";
    }
}
