package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.api.WikiScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Wiki 目录 / 章节读取与引用复核仓库（P018 §5.2）。
 *
 * <p>JDBC 路径不经过 MyBatis {@code TenantSqlInterceptor}，每个语句前都经
 * {@link KnowledgeJdbcScope#activate} 绑定事务局部 RLS GUC；所有语句同时显式携带
 * {@code (tenant_id, community_id)} 与受众可见性谓词（RLS 之外的双保险）。</p>
 */
@Repository
public class KnowledgeWikiRepository {

    private final JdbcTemplate jdbc;

    public KnowledgeWikiRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 目录行（已发布修订版投影；{@code headingsJson} 由调用方解析）。 */
    public record WikiIndexRow(
            UUID pageId,
            UUID versionId,
            String title,
            String pageType,
            String category,
            String summary,
            List<String> aliases,
            String headingsJson) {
    }

    /** 章节行（按请求页顺序与章节 ordinal 排序）。 */
    public record WikiSectionRow(
            UUID pageId,
            UUID versionId,
            String title,
            String category,
            UUID sectionId,
            String anchor,
            String heading,
            List<String> headingPath,
            String content) {
    }

    /** 1 跳关联提示行；{@code sourcePageId} 为提示归属页（被读页）。 */
    public record WikiHintRow(
            String relation,
            UUID sourcePageId,
            UUID targetPageId,
            String targetTitle,
            String targetSummary) {
    }

    /** 员工助手 Wiki 修订版检索候选页行（P018 Phase 3 Q7）。 */
    public record WikiSearchPageRow(
            UUID pageId,
            UUID versionId,
            int revisionNo,
            String title,
            String pageType,
            String category,
            String summary,
            List<String> aliases,
            String headingsJson) {
    }

    /**
     * 按 {@link WikiScope}、关键字与可选 {@code pageType} 在全部已发布修订版与章节中做 SQL 直查（P018 Phase 3 Q7）。
     *
     * <p>覆盖社区内全部已发布页面（不受 100 页扫描上限截断），并对 LIKE 通配符显式转义。</p>
     */
    public List<WikiSearchPageRow> searchDirectPublishedPages(
            WikiScope scope, String keyword, String pageType, int maxPages) {
        if (maxPages <= 0 || keyword == null || keyword.isBlank()) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        String likePattern = "%" + escapeLike(keyword.trim()) + "%";
        List<Object> args = new ArrayList<>();
        args.add(scope.tenantId());
        args.add(scope.communityId());
        String pageTypeClause = "";
        if (pageType != null && !pageType.isBlank()) {
            pageTypeClause = "   AND a.page_type = ?\n";
            args.add(pageType);
        }
        args.add(likePattern);
        args.add(likePattern);
        args.add(likePattern);
        args.add(likePattern);
        args.add(likePattern);
        args.add(likePattern);
        addScopeArgs(args, scope);
        args.add(maxPages);
        return jdbc.query("""
                SELECT a.id AS page_id, a.published_version_id AS version_id,
                       v.version_no AS revision_no, v.title, a.page_type, v.category,
                       v.summary, v.aliases, v.headings_json::text AS headings_json
                  FROM knowledge_article a
                  JOIN knowledge_article_version v
                    ON v.tenant_id = a.tenant_id AND v.community_id = a.community_id
                   AND v.id = a.published_version_id
                 WHERE a.tenant_id = ? AND a.community_id = ?
                   AND a.status = 'PUBLISHED'
                   AND v.status = 'PUBLISHED'
                """ + pageTypeClause + """
                   AND (v.title ILIKE ? ESCAPE '\\'
                        OR COALESCE(v.summary, '') ILIKE ? ESCAPE '\\'
                        OR EXISTS (
                            SELECT 1 FROM unnest(COALESCE(v.aliases, ARRAY[]::text[])) al
                             WHERE al ILIKE ? ESCAPE '\\'
                        )
                        OR EXISTS (
                            SELECT 1 FROM jsonb_array_elements_text(
                                CASE WHEN jsonb_typeof(v.headings_json) = 'array'
                                     THEN v.headings_json ELSE '[]'::jsonb END
                            ) hd
                             WHERE hd ILIKE ? ESCAPE '\\'
                        )
                        OR EXISTS (
                            SELECT 1 FROM knowledge_section s
                             WHERE s.tenant_id = v.tenant_id AND s.community_id = v.community_id
                               AND s.version_id = v.id
                               AND (COALESCE(s.heading, '') ILIKE ? ESCAPE '\\'
                                    OR COALESCE(s.content, '') ILIKE ? ESCAPE '\\')
                        ))
                """ + audiencePredicate("a") + """
                 ORDER BY v.category NULLS LAST, v.title, a.id
                 LIMIT ?
                """, (rs, rowNum) -> new WikiSearchPageRow(
                        rs.getObject("page_id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getInt("revision_no"),
                        rs.getString("title"),
                        rs.getString("page_type"),
                        rs.getString("category"),
                        rs.getString("summary"),
                        textArray(rs.getArray("aliases")),
                        rs.getString("headings_json")),
                args.toArray());
    }

    /**
     * 按 {@link WikiScope} 与可选 {@code pageType} 拉取有界已发布修订版候选（P018 Phase 3 Q7，用于 n-gram 回退）。
     */
    public List<WikiSearchPageRow> listPublishedSearchPages(
            WikiScope scope, String pageType, int maxPages) {
        if (maxPages <= 0) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        List<Object> args = new ArrayList<>();
        args.add(scope.tenantId());
        args.add(scope.communityId());
        String pageTypeClause = "";
        if (pageType != null && !pageType.isBlank()) {
            pageTypeClause = "   AND a.page_type = ?\n";
            args.add(pageType);
        }
        addScopeArgs(args, scope);
        args.add(maxPages);
        return jdbc.query("""
                SELECT a.id AS page_id, a.published_version_id AS version_id,
                       v.version_no AS revision_no, v.title, a.page_type, v.category,
                       v.summary, v.aliases, v.headings_json::text AS headings_json
                  FROM knowledge_article a
                  JOIN knowledge_article_version v
                    ON v.tenant_id = a.tenant_id AND v.community_id = a.community_id
                   AND v.id = a.published_version_id
                 WHERE a.tenant_id = ? AND a.community_id = ?
                   AND a.status = 'PUBLISHED'
                   AND v.status = 'PUBLISHED'
                """ + pageTypeClause + audiencePredicate("a") + """
                 ORDER BY v.category NULLS LAST, v.title, a.id
                 LIMIT ?
                """, (rs, rowNum) -> new WikiSearchPageRow(
                        rs.getObject("page_id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getInt("revision_no"),
                        rs.getString("title"),
                        rs.getString("page_type"),
                        rs.getString("category"),
                        rs.getString("summary"),
                        textArray(rs.getArray("aliases")),
                        rs.getString("headings_json")),
                args.toArray());
    }

    /**
     * 查询当前调用方在给定页面上“有权知晓的受众标签子集”（绝不泄露隐藏受众，P018 Phase 3 Q7）。
     */
    public Map<UUID, List<String>> findVisibleAudiences(WikiScope scope, Collection<UUID> pageIds) {
        if (pageIds.isEmpty()) {
            return Map.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        List<Object> args = new ArrayList<>(
                List.of(scope.tenantId(), scope.communityId(), csv(pageIds)));
        addScopeArgs(args, scope);
        Map<UUID, List<String>> grouped = new LinkedHashMap<>();
        jdbc.query("""
                SELECT aud.article_id, aud.audience
                  FROM knowledge_article_audience aud
                 WHERE aud.tenant_id = ? AND aud.community_id = ?
                   AND aud.article_id = ANY(string_to_array(?, ',')::uuid[])
                   AND aud.audience = ANY(string_to_array(?, ','))
                   AND (aud.audience <> 'STAFF'
                        OR 'ROLE-001' = ANY(string_to_array(?, ','))
                        OR (aud.allowed_roles IS NOT NULL
                            AND cardinality(aud.allowed_roles) > 0
                            AND aud.allowed_roles && string_to_array(?, ',')))
                 ORDER BY aud.article_id, aud.audience
                """, rs -> {
                    UUID articleId = rs.getObject("article_id", UUID.class);
                    grouped.computeIfAbsent(articleId, key -> new ArrayList<>())
                            .add(rs.getString("audience"));
                }, args.toArray());
        return grouped;
    }

    /**
     * 当前 {@link WikiScope} 下全部 {@code PUBLISHED} 页目录。
     *
     * <p>排序固定为分类、标题、页面 ID（不引入时间新鲜度降权，ADR-024 #2）。</p>
     */
    public List<WikiIndexRow> listPublishedPages(WikiScope scope) {
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        List<Object> args = new ArrayList<>();
        args.add(scope.tenantId());
        args.add(scope.communityId());
        addScopeArgs(args, scope);
        return jdbc.query("""
                SELECT a.id AS page_id, a.published_version_id AS version_id, v.title,
                       a.page_type, v.category, v.summary, v.aliases, v.headings_json::text AS headings_json
                  FROM knowledge_article a
                  JOIN knowledge_article_version v
                    ON v.tenant_id = a.tenant_id AND v.community_id = a.community_id
                   AND v.id = a.published_version_id
                 WHERE a.tenant_id = ? AND a.community_id = ?
                   AND a.status = 'PUBLISHED'
                   AND v.status = 'PUBLISHED'
                """ + audiencePredicate("a") + """
                 ORDER BY v.category NULLS LAST, v.title, a.id
                """, (rs, rowNum) -> new WikiIndexRow(
                        rs.getObject("page_id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getString("title"),
                        rs.getString("page_type"),
                        rs.getString("category"),
                        rs.getString("summary"),
                        textArray(rs.getArray("aliases")),
                        rs.getString("headings_json")),
                args.toArray());
    }

    /**
     * 入向 {@code SUPERSEDES}（新页 → 旧页）中唯一确定的替代页。
     *
     * <p>仅统计 {@code status='ACTIVE'} 且替代页 {@code PUBLISHED}、符合当前
     * {@link WikiScope} 的链接；同一页多链接时按替代页 ID 取最小，保证确定性。</p>
     */
    public Map<UUID, UUID> findSupersededByPageIds(WikiScope scope, Collection<UUID> pageIds) {
        if (pageIds.isEmpty()) {
            return Map.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        String idsCsv = csv(pageIds);
        List<Object> args = new ArrayList<>(List.of(scope.tenantId(), scope.communityId(), idsCsv));
        addScopeArgs(args, scope);
        Map<UUID, UUID> result = new LinkedHashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (l.to_article_id) l.to_article_id, l.from_article_id
                  FROM knowledge_link l
                  JOIN knowledge_article f
                    ON f.tenant_id = l.tenant_id AND f.community_id = l.community_id
                   AND f.id = l.from_article_id
                 WHERE l.tenant_id = ? AND l.community_id = ?
                   AND l.status = 'ACTIVE' AND l.relation = 'SUPERSEDES'
                   AND l.to_article_id = ANY(string_to_array(?, ',')::uuid[])
                   AND f.status = 'PUBLISHED'
                """ + audiencePredicate("f") + """
                 ORDER BY l.to_article_id, l.from_article_id
                """, rs -> {
                    result.put(rs.getObject("to_article_id", UUID.class),
                            rs.getObject("from_article_id", UUID.class));
                }, args.toArray());
        return result;
    }

    /** 按页批量读取已发布章节预览（SQL 侧截断正文长度，防止检索路径拉爆堆内存）。 */
    public List<WikiSectionRow> listPublishedSectionsPreview(
            WikiScope scope, List<UUID> pageIds, int maxContentChars) {
        if (pageIds.isEmpty() || maxContentChars <= 0) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        String idsCsv = csv(pageIds);
        List<Object> args = new ArrayList<>(
                List.of(maxContentChars, scope.tenantId(), scope.communityId(), idsCsv));
        addScopeArgs(args, scope);
        args.add(idsCsv);
        return jdbc.query("""
                SELECT a.id AS page_id, a.published_version_id AS version_id, v.title, v.category,
                       s.id AS section_id, s.anchor, s.heading, s.heading_path,
                       LEFT(s.content, ?) AS content
                  FROM knowledge_article a
                  JOIN knowledge_article_version v
                    ON v.tenant_id = a.tenant_id AND v.community_id = a.community_id
                   AND v.id = a.published_version_id
                  JOIN knowledge_section s
                    ON s.tenant_id = v.tenant_id AND s.community_id = v.community_id
                   AND s.version_id = v.id
                 WHERE a.tenant_id = ? AND a.community_id = ?
                   AND a.id = ANY(string_to_array(?, ',')::uuid[])
                   AND a.status = 'PUBLISHED'
                   AND v.status = 'PUBLISHED'
                """ + audiencePredicate("a") + """
                 ORDER BY array_position(string_to_array(?, ',')::uuid[], a.id), s.ordinal
                """, (rs, rowNum) -> new WikiSectionRow(
                        rs.getObject("page_id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getString("title"),
                        rs.getString("category"),
                        rs.getObject("section_id", UUID.class),
                        rs.getString("anchor"),
                        rs.getString("heading"),
                        textArray(rs.getArray("heading_path")),
                        rs.getString("content")),
                args.toArray());
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** 按页批量读取已发布章节（含已发布修订版标题/分类）。 */
    public List<WikiSectionRow> listPublishedSections(WikiScope scope, List<UUID> pageIds) {
        if (pageIds.isEmpty()) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        String idsCsv = csv(pageIds);
        List<Object> args = new ArrayList<>(List.of(scope.tenantId(), scope.communityId(), idsCsv));
        addScopeArgs(args, scope);
        args.add(idsCsv);
        return jdbc.query("""
                SELECT a.id AS page_id, a.published_version_id AS version_id, v.title, v.category,
                       s.id AS section_id, s.anchor, s.heading, s.heading_path, s.content
                  FROM knowledge_article a
                  JOIN knowledge_article_version v
                    ON v.tenant_id = a.tenant_id AND v.community_id = a.community_id
                   AND v.id = a.published_version_id
                  JOIN knowledge_section s
                    ON s.tenant_id = v.tenant_id AND s.community_id = v.community_id
                   AND s.version_id = v.id
                 WHERE a.tenant_id = ? AND a.community_id = ?
                   AND a.id = ANY(string_to_array(?, ',')::uuid[])
                   AND a.status = 'PUBLISHED'
                   AND v.status = 'PUBLISHED'
                """ + audiencePredicate("a") + """
                 ORDER BY array_position(string_to_array(?, ',')::uuid[], a.id), s.ordinal
                """, (rs, rowNum) -> new WikiSectionRow(
                        rs.getObject("page_id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getString("title"),
                        rs.getString("category"),
                        rs.getObject("section_id", UUID.class),
                        rs.getString("anchor"),
                        rs.getString("heading"),
                        textArray(rs.getArray("heading_path")),
                        rs.getString("content")),
                args.toArray());
    }

    /**
     * 1 跳关联提示：入向 {@code SUPERSEDES} 与出向 {@code PREREQUISITE}。
     *
     * <p>对端必须 {@code PUBLISHED} 且符合当前 {@link WikiScope}；链接必须
     * {@code ACTIVE}（{@code PROPOSED}/{@code REJECTED} 一律不提示）。</p>
     */
    public List<WikiHintRow> listLinkedHints(WikiScope scope, List<UUID> pageIds) {
        if (pageIds.isEmpty()) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        String idsCsv = csv(pageIds);
        List<Object> args = new ArrayList<>(
                List.of(scope.tenantId(), scope.communityId(), idsCsv, idsCsv));
        addScopeArgs(args, scope);
        return jdbc.query("""
                SELECT l.relation,
                       CASE WHEN l.relation = 'SUPERSEDES' THEN l.to_article_id ELSE l.from_article_id END
                           AS source_page_id,
                       tgt.id AS target_page_id, tv.title AS target_title, tv.summary AS target_summary
                  FROM knowledge_link l
                  JOIN knowledge_article tgt
                    ON tgt.tenant_id = l.tenant_id AND tgt.community_id = l.community_id
                   AND tgt.id = CASE WHEN l.relation = 'SUPERSEDES'
                                     THEN l.from_article_id ELSE l.to_article_id END
                  JOIN knowledge_article_version tv
                    ON tv.tenant_id = tgt.tenant_id AND tv.community_id = tgt.community_id
                   AND tv.id = tgt.published_version_id
                 WHERE l.tenant_id = ? AND l.community_id = ?
                   AND l.status = 'ACTIVE'
                   AND ((l.relation = 'SUPERSEDES'
                         AND l.to_article_id = ANY(string_to_array(?, ',')::uuid[]))
                     OR (l.relation = 'PREREQUISITE'
                         AND l.from_article_id = ANY(string_to_array(?, ',')::uuid[])))
                   AND tgt.status = 'PUBLISHED'
                   AND tv.status = 'PUBLISHED'
                """ + audiencePredicate("tgt") + """
                 ORDER BY l.relation, tv.title, tgt.id
                """, (rs, rowNum) -> new WikiHintRow(
                        rs.getString("relation"),
                        rs.getObject("source_page_id", UUID.class),
                        rs.getObject("target_page_id", UUID.class),
                        rs.getString("target_title"),
                        rs.getString("target_summary")),
                args.toArray());
    }

    /**
     * 引用复核：返回确实满足「双域 + 已发布修订版 + 页面 PUBLISHED + 受众可见」的章节 ID。
     *
     * <p>调用方以 {@code valid.size() == 请求数} 判定证据全部有效。</p>
     */
    public Set<UUID> findEvidenceSectionIds(WikiScope scope, Collection<UUID> sectionIds) {
        if (sectionIds.isEmpty()) {
            return Set.of();
        }
        KnowledgeJdbcScope.activate(jdbc, scope.tenantId(), scope.communityId());
        List<Object> args = new ArrayList<>(
                List.of(scope.tenantId(), scope.communityId(), csv(sectionIds)));
        addScopeArgs(args, scope);
        return Set.copyOf(jdbc.queryForList("""
                SELECT s.id
                  FROM knowledge_section s
                  JOIN knowledge_article_version v
                    ON v.tenant_id = s.tenant_id AND v.community_id = s.community_id
                   AND v.id = s.version_id
                  JOIN knowledge_article a
                    ON a.tenant_id = v.tenant_id AND a.community_id = v.community_id
                   AND a.id = v.article_id
                 WHERE s.tenant_id = ? AND s.community_id = ?
                   AND s.id = ANY(string_to_array(?, ',')::uuid[])
                   AND v.status = 'PUBLISHED'
                   AND a.status = 'PUBLISHED'
                   AND a.published_version_id = v.id
                """ + audiencePredicate("a"), UUID.class, args.toArray()));
    }

    /**
     * 受众可见性谓词：受众在允许集合内，且 STAFF 受众命中活角色白名单
     * （{@code ROLE-001} 是唯一经理角色，不受 {@code allowed_roles} 限制）。
     */
    private static String audiencePredicate(String articleAlias) {
        return """
                  AND EXISTS (
                      SELECT 1 FROM knowledge_article_audience aud
                       WHERE aud.tenant_id = %1$s.tenant_id
                         AND aud.community_id = %1$s.community_id
                         AND aud.article_id = %1$s.id
                         AND aud.audience = ANY(string_to_array(?, ','))
                         AND (aud.audience <> 'STAFF'
                              OR 'ROLE-001' = ANY(string_to_array(?, ','))
                              OR (aud.allowed_roles IS NOT NULL
                                  AND cardinality(aud.allowed_roles) > 0
                                  AND aud.allowed_roles && string_to_array(?, ','))))
                """.formatted(articleAlias);
    }

    private static void addScopeArgs(List<Object> args, WikiScope scope) {
        args.add(csv(scope.allowedAudiences()));
        args.add(KnowledgeJdbcScope.csvOrNone(scope.activeStaffRoles()));
        args.add(KnowledgeJdbcScope.csvOrNone(scope.activeStaffRoles()));
    }

    private static String csv(Collection<?> values) {
        return String.join(",", values.stream().map(String::valueOf).toList());
    }

    private static List<String> textArray(Array array) {
        if (array == null) {
            return List.of();
        }
        try {
            Object value = array.getArray();
            if (value instanceof Object[] items) {
                List<String> result = new ArrayList<>(items.length);
                for (Object item : items) {
                    result.add(item == null ? "" : item.toString());
                }
                return List.copyOf(result);
            }
            return List.of();
        } catch (SQLException failure) {
            throw new IllegalStateException("读取文本数组失败", failure);
        }
    }
}
