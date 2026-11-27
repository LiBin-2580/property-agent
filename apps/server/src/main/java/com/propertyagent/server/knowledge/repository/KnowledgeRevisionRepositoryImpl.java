package com.propertyagent.server.knowledge.repository;

import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.knowledge.domain.KnowledgeCitation;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.domain.KnowledgeRevisionSummary;
import com.propertyagent.server.knowledge.domain.KnowledgeSection;
import com.propertyagent.server.knowledge.domain.KnowledgeSectionDraft;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 内容修订版 / 章节 / 来源引用仓库实现（JdbcTemplate，P018）。
 *
 * <p>JDBC 路径不经过 MyBatis 的 {@code TenantSqlInterceptor}，每个方法先显式设置
 * 事务局部双域 GUC（与 {@code BillingRepository} / {@code ToolPipeline} 同模式）；
 * 参数化 SQL 之外的所有谓词均为常量，不拼接用户输入。</p>
 */
@Repository
public class KnowledgeRevisionRepositoryImpl implements KnowledgeRevisionRepository {

    private static final String COLUMNS = """
            id, tenant_id, community_id, article_id, version_no, title, summary, aliases, category,
            content_md, headings_json::text AS headings_json, content_hash, status, source_kind,
            parent_version_id, curation_job_id, source_gap_id, reviewed_by, reviewed_at,
            published_by, published_at, reject_reason, created_by, created_at, updated_at
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public KnowledgeRevisionRepositoryImpl(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<KnowledgeRevision> findWorkingVersion(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ?"
                        + " AND status IN ('DRAFT', 'IN_REVIEW')"
                        + " ORDER BY version_no DESC LIMIT 1",
                revisionMapper(), tenantId, communityId, articleId).stream().findFirst();
    }

    @Override
    public Optional<KnowledgeRevision> findPublishedVersion(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + prefixedColumns("v") + " FROM knowledge_article_version v"
                        + " JOIN knowledge_article a ON a.tenant_id = v.tenant_id"
                        + " AND a.community_id = v.community_id AND a.id = v.article_id"
                        + " AND a.published_version_id = v.id"
                        + " WHERE v.tenant_id = ? AND v.community_id = ? AND v.article_id = ?",
                revisionMapper(), tenantId, communityId, articleId).stream().findFirst();
    }

    @Override
    public Optional<KnowledgeRevision> findLatestSuperseded(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ?"
                        + " AND status = 'SUPERSEDED'"
                        + " ORDER BY version_no DESC LIMIT 1",
                revisionMapper(), tenantId, communityId, articleId).stream().findFirst();
    }

    @Override
    public List<KnowledgeRevision> listRevisions(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ?"
                        + " ORDER BY version_no DESC",
                revisionMapper(), tenantId, communityId, articleId);
    }

    @Override
    public Optional<KnowledgeRevision> findRevisionById(UUID tenantId, UUID communityId,
                                                        UUID articleId, UUID revisionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ? AND id = ?",
                revisionMapper(), tenantId, communityId, articleId, revisionId).stream().findFirst();
    }

    @Override
    public int countVersions(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        Integer count = jdbc.queryForObject("SELECT count(*) FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ?",
                Integer.class, tenantId, communityId, articleId);
        return count == null ? 0 : count;
    }

    @Override
    public int maxVersionNo(UUID tenantId, UUID communityId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        Integer max = jdbc.queryForObject("SELECT coalesce(max(version_no), 0)"
                        + " FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND article_id = ?",
                Integer.class, tenantId, communityId, articleId);
        return max == null ? 0 : max;
    }

    @Override
    public void insertVersion(KnowledgeRevision revision) {
        KnowledgeJdbcScope.activate(jdbc, revision.tenantId(), revision.communityId());
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO knowledge_article_version
                        (id, tenant_id, community_id, article_id, version_no, title, summary, aliases,
                         category, content_md, headings_json, content_hash, status, source_kind,
                         parent_version_id, curation_job_id, source_gap_id, published_by, published_at,
                         created_by, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """);
            ps.setObject(1, revision.id());
            ps.setObject(2, revision.tenantId());
            ps.setObject(3, revision.communityId());
            ps.setObject(4, revision.articleId());
            ps.setInt(5, revision.versionNo());
            ps.setString(6, revision.title());
            ps.setString(7, revision.summary());
            ps.setArray(8, textArray(con, revision.aliases()));
            ps.setString(9, revision.category());
            ps.setString(10, revision.contentMd());
            ps.setString(11, headingsJson(revision.headings()));
            ps.setString(12, revision.contentHash());
            ps.setString(13, revision.status());
            ps.setString(14, revision.sourceKind());
            ps.setObject(15, revision.parentVersionId());
            ps.setObject(16, revision.curationJobId());
            ps.setObject(17, revision.sourceGapId());
            ps.setObject(18, revision.publishedBy());
            ps.setTimestamp(19, timestamp(revision.publishedAt()));
            ps.setObject(20, revision.createdBy());
            ps.setTimestamp(21, timestamp(revision.createdAt()));
            ps.setTimestamp(22, timestamp(revision.updatedAt()));
            return ps;
        });
    }

    @Override
    public void updateWorkingContent(KnowledgeRevision revision) {
        KnowledgeJdbcScope.activate(jdbc, revision.tenantId(), revision.communityId());
        jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    UPDATE knowledge_article_version
                       SET title = ?, summary = ?, aliases = ?, category = ?, content_md = ?,
                           headings_json = ?::jsonb, content_hash = ?, updated_at = ?
                     WHERE tenant_id = ? AND community_id = ? AND id = ?
                    """);
            ps.setString(1, revision.title());
            ps.setString(2, revision.summary());
            ps.setArray(3, textArray(con, revision.aliases()));
            ps.setString(4, revision.category());
            ps.setString(5, revision.contentMd());
            ps.setString(6, headingsJson(revision.headings()));
            ps.setString(7, revision.contentHash());
            ps.setTimestamp(8, timestamp(revision.updatedAt()));
            ps.setObject(9, revision.tenantId());
            ps.setObject(10, revision.communityId());
            ps.setObject(11, revision.id());
            return ps;
        });
    }

    @Override
    public void updateStatus(UUID tenantId, UUID communityId, UUID versionId, String status,
                             UUID reviewedBy, UUID publishedBy, String rejectReason) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        StringBuilder sql = new StringBuilder(
                "UPDATE knowledge_article_version SET status = ?, updated_at = now()");
        List<Object> args = new ArrayList<>();
        args.add(status);
        if (KnowledgeRevision.STATUS_PUBLISHED.equals(status)) {
            sql.append(", published_by = ?, published_at = now(), reviewed_by = ?, reviewed_at = now()");
            args.add(publishedBy);
            args.add(reviewedBy);
        } else if (KnowledgeRevision.STATUS_REJECTED.equals(status)) {
            sql.append(", reviewed_by = ?, reviewed_at = now(), reject_reason = ?");
            args.add(reviewedBy);
            args.add(rejectReason);
        }
        sql.append(" WHERE tenant_id = ? AND community_id = ? AND id = ?");
        args.add(tenantId);
        args.add(communityId);
        args.add(versionId);
        jdbc.update(sql.toString(), args.toArray());
    }

    @Override
    public void deleteSections(UUID tenantId, UUID communityId, UUID versionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.update("DELETE FROM knowledge_section"
                        + " WHERE tenant_id = ? AND community_id = ? AND version_id = ?",
                tenantId, communityId, versionId);
    }

    @Override
    public void insertSections(UUID tenantId, UUID communityId, UUID versionId,
                               List<KnowledgeSectionDraft> sections) {
        if (sections.isEmpty()) {
            return;
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.batchUpdate("""
                        INSERT INTO knowledge_section
                            (id, tenant_id, community_id, version_id, ordinal, heading, heading_path,
                             anchor, content, char_count, content_hash)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                sections.stream().map(section -> new Object[]{
                        UUID.randomUUID(), tenantId, communityId, versionId, section.ordinal(),
                        section.heading(), toTextArrayLiteral(section.headingPath()), section.anchor(),
                        section.content(), section.charCount(), section.contentHash()
                }).toList(),
                new int[]{java.sql.Types.OTHER, java.sql.Types.OTHER, java.sql.Types.OTHER,
                        java.sql.Types.OTHER, java.sql.Types.INTEGER, java.sql.Types.VARCHAR,
                        java.sql.Types.OTHER, java.sql.Types.VARCHAR, java.sql.Types.VARCHAR,
                        java.sql.Types.INTEGER, java.sql.Types.VARCHAR});
    }

    @Override
    public void insertCitations(UUID tenantId, UUID communityId, UUID versionId,
                                List<KnowledgeCitation> citations) {
        if (citations.isEmpty()) {
            return;
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.batchUpdate("""
                        INSERT INTO knowledge_citation
                            (id, tenant_id, community_id, version_id, section_id, source_type,
                             source_ref_id, source_ref_text, locator, quote, verified)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                citations.stream().map(citation -> new Object[]{
                        citation.id(), tenantId, communityId, versionId, citation.sectionId(),
                        citation.sourceType(), citation.sourceRefId(), citation.sourceRefText(),
                        citation.locator(), citation.quote(), citation.verified()
                }).toList());
    }

    @Override
    public List<KnowledgeSection> listSections(UUID tenantId, UUID communityId, UUID versionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                        SELECT id, version_id, ordinal, heading, heading_path, anchor, content,
                               char_count, content_hash
                          FROM knowledge_section
                         WHERE tenant_id = ? AND community_id = ? AND version_id = ?
                         ORDER BY ordinal
                        """,
                (rs, rowNum) -> new KnowledgeSection(
                        rs.getObject("id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getInt("ordinal"),
                        rs.getString("heading"),
                        textList(rs, "heading_path"),
                        rs.getString("anchor"),
                        rs.getString("content"),
                        rs.getInt("char_count"),
                        rs.getString("content_hash")),
                tenantId, communityId, versionId);
    }

    @Override
    public Map<String, UUID> copySections(UUID tenantId, UUID communityId,
                                          UUID fromVersionId, UUID toVersionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.update("""
                        INSERT INTO knowledge_section
                            (id, tenant_id, community_id, version_id, ordinal, heading, heading_path,
                             anchor, content, char_count, content_hash)
                        SELECT gen_random_uuid(), tenant_id, community_id, ?, ordinal, heading,
                               heading_path, anchor, content, char_count, content_hash
                          FROM knowledge_section
                         WHERE tenant_id = ? AND community_id = ? AND version_id = ?
                        """,
                toVersionId, tenantId, communityId, fromVersionId);
        Map<String, UUID> byAnchor = new LinkedHashMap<>();
        jdbc.query("SELECT anchor, id FROM knowledge_section"
                        + " WHERE tenant_id = ? AND community_id = ? AND version_id = ? ORDER BY ordinal",
                rs -> {
                    byAnchor.put(rs.getString("anchor"), rs.getObject("id", UUID.class));
                },
                tenantId, communityId, toVersionId);
        return byAnchor;
    }

    @Override
    public List<KnowledgeCitation> listCitations(UUID tenantId, UUID communityId, UUID versionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                        SELECT c.id, c.version_id, c.section_id, c.source_type, c.source_ref_id,
                               c.source_ref_text, c.locator, c.quote, c.verified,
                               (d.cleanup_status = 'DELETED') AS source_archived
                          FROM knowledge_citation c
                          LEFT JOIN knowledge_source_document d
                            ON c.source_type = 'IMPORT_DOCUMENT'
                           AND d.tenant_id = c.tenant_id
                           AND d.community_id = c.community_id
                           AND d.id = c.source_ref_id
                         WHERE c.tenant_id = ? AND c.community_id = ? AND c.version_id = ?
                         ORDER BY c.created_at, c.id
                        """,
                (rs, rowNum) -> new KnowledgeCitation(
                        rs.getObject("id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getObject("section_id", UUID.class),
                        rs.getString("source_type"),
                        rs.getObject("source_ref_id", UUID.class),
                        rs.getString("source_ref_text"),
                        rs.getString("locator"),
                        rs.getString("quote"),
                        rs.getBoolean("verified"),
                        rs.getObject("source_archived") != null && rs.getBoolean("source_archived")),
                tenantId, communityId, versionId);
    }

    @Override
    public void updateCitationVerified(UUID tenantId, UUID communityId, UUID citationId, boolean verified) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.update("UPDATE knowledge_citation SET verified = ?"
                        + " WHERE tenant_id = ? AND community_id = ? AND id = ?",
                verified, tenantId, communityId, citationId);
    }

    @Override
    public int updateCitationContent(UUID tenantId, UUID communityId, UUID citationId,
                                     String quote, String locator) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("UPDATE knowledge_citation SET quote = ?, locator = ?"
                        + " WHERE tenant_id = ? AND community_id = ? AND id = ?",
                quote, locator, tenantId, communityId, citationId);
    }

    @Override
    public int deleteCitation(UUID tenantId, UUID communityId, UUID citationId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("DELETE FROM knowledge_citation"
                        + " WHERE tenant_id = ? AND community_id = ? AND id = ?",
                tenantId, communityId, citationId);
    }

    @Override
    public void copyCitations(UUID tenantId, UUID communityId, UUID fromVersionId, UUID toVersionId,
                              Map<String, UUID> sectionIdByAnchor) {
        List<KnowledgeCitation> source = listCitations(tenantId, communityId, fromVersionId);
        if (source.isEmpty()) {
            return;
        }
        Map<UUID, String> anchorByOldSection = new LinkedHashMap<>();
        for (KnowledgeSection section : listSections(tenantId, communityId, fromVersionId)) {
            anchorByOldSection.put(section.id(), section.anchor());
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        // 批量写入（编码约定 §2.6：禁止循环单条 insert）。
        jdbc.batchUpdate("""
                        INSERT INTO knowledge_citation
                            (id, tenant_id, community_id, version_id, section_id, source_type,
                             source_ref_id, source_ref_text, locator, quote, verified)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                source.stream().map(citation -> {
                    UUID targetSection = null;
                    if (citation.sectionId() != null) {
                        String anchor = anchorByOldSection.get(citation.sectionId());
                        targetSection = anchor == null ? null : sectionIdByAnchor.get(anchor);
                    }
                    return new Object[]{
                            UUID.randomUUID(), tenantId, communityId, toVersionId, targetSection,
                            citation.sourceType(), citation.sourceRefId(), citation.sourceRefText(),
                            citation.locator(), citation.quote(), citation.verified()
                    };
                }).toList());
    }

    @Override
    public Optional<String> findSourceDocumentText(UUID tenantId, UUID communityId, UUID sourceDocumentId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        // extracted_text 在 90 天原件清理时置 NULL：显式过滤，避免 null 元素进入 Optional。
        return jdbc.query("SELECT extracted_text FROM knowledge_source_document"
                        + " WHERE tenant_id = ? AND community_id = ? AND id = ?"
                        + " AND extracted_text IS NOT NULL",
                (rs, rowNum) -> rs.getString(1), tenantId, communityId, sourceDocumentId)
                .stream().findFirst();
    }

    @Override
    public Optional<String> findVersionContent(UUID tenantId, UUID communityId, UUID versionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT content_md FROM knowledge_article_version"
                        + " WHERE tenant_id = ? AND community_id = ? AND id = ?",
                (rs, rowNum) -> rs.getString(1), tenantId, communityId, versionId)
                .stream().findFirst();
    }

    @Override
    public List<KnowledgeRevisionSummary> listRevisionSummaries(
            UUID tenantId, UUID communityId, java.util.Collection<UUID> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        UUID[] ids = articleIds.toArray(new UUID[0]);
        return jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT v.article_id, v.id, v.version_no, v.status, v.summary, v.aliases,
                           (v.id = a.published_version_id) AS is_published
                      FROM knowledge_article_version v
                      JOIN knowledge_article a
                        ON a.tenant_id = v.tenant_id AND a.community_id = v.community_id
                       AND a.id = v.article_id
                     WHERE v.tenant_id = ? AND v.community_id = ? AND v.article_id = ANY(?)
                       AND (v.status IN ('DRAFT', 'IN_REVIEW') OR v.id = a.published_version_id
                            OR v.id = (SELECT v2.id FROM knowledge_article_version v2
                                        WHERE v2.tenant_id = v.tenant_id
                                          AND v2.community_id = v.community_id
                                          AND v2.article_id = v.article_id
                                          AND v2.status IN ('PUBLISHED', 'SUPERSEDED')
                                        ORDER BY v2.version_no DESC LIMIT 1))
                     ORDER BY v.article_id, v.version_no DESC
                    """);
            ps.setObject(1, tenantId);
            ps.setObject(2, communityId);
            ps.setArray(3, con.createArrayOf("uuid", ids));
            return ps;
        }, (rs, rowNum) -> new KnowledgeRevisionSummary(
                rs.getObject("article_id", UUID.class),
                rs.getObject("id", UUID.class),
                rs.getInt("version_no"),
                rs.getString("status"),
                rs.getString("summary"),
                textList(rs, "aliases"),
                rs.getBoolean("is_published")));
    }

    // ---------- 私有辅助 ----------


    private RowMapper<KnowledgeRevision> revisionMapper() {
        return (rs, rowNum) -> new KnowledgeRevision(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class),
                rs.getObject("article_id", UUID.class),
                rs.getInt("version_no"),
                rs.getString("title"),
                rs.getString("summary"),
                textList(rs, "aliases"),
                rs.getString("category"),
                rs.getString("content_md"),
                headings(rs.getString("headings_json")),
                rs.getString("content_hash"),
                rs.getString("status"),
                rs.getString("source_kind"),
                rs.getObject("parent_version_id", UUID.class),
                rs.getObject("curation_job_id", UUID.class),
                rs.getObject("source_gap_id", UUID.class),
                rs.getObject("reviewed_by", UUID.class),
                instant(rs, "reviewed_at"),
                rs.getObject("published_by", UUID.class),
                instant(rs, "published_at"),
                rs.getString("reject_reason"),
                rs.getObject("created_by", UUID.class),
                instant(rs, "created_at"),
                instant(rs, "updated_at"));
    }

    private static String prefixedColumns(String alias) {
        StringBuilder builder = new StringBuilder();
        for (String column : COLUMNS.split(",")) {
            String trimmed = column.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(", ");
            }
            int asIndex = trimmed.indexOf(" AS ");
            if (asIndex > 0) {
                builder.append(alias).append('.').append(trimmed, 0, asIndex)
                        .append(trimmed.substring(asIndex));
            } else {
                builder.append(alias).append('.').append(trimmed);
            }
        }
        return builder.toString();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static java.sql.Timestamp timestamp(Instant value) {
        return value == null ? null : java.sql.Timestamp.from(value);
    }

    private static Array textArray(java.sql.Connection con, List<String> values) throws SQLException {
        return con.createArrayOf("text", values == null ? new String[0] : values.toArray(new String[0]));
    }

    /** 批量插入时无法取得连接，使用 PostgreSQL 数组字面量并声明 OTHER 类型。 */
    private static String toTextArrayLiteral(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "{}";
        }
        StringBuilder builder = new StringBuilder("{");
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append('"')
                    .append(values.get(index).replace("\\", "\\\\").replace("\"", "\\\""))
                    .append('"');
        }
        return builder.append('}').toString();
    }

    private static List<String> textList(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        if (array == null) {
            return List.of();
        }
        String[] values = (String[]) array.getArray();
        return values == null ? List.of() : List.of(values);
    }

    private List<String> headings(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return List.of(objectMapper.readValue(json, String[].class));
    }

    private String headingsJson(List<String> headings) {
        return objectMapper.writeValueAsString(headings == null ? List.of() : headings);
    }
}
