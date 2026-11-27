package com.propertyagent.server.knowledge.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 知识缺口写入、管理查询与闭环关联仓库（P018 §5.2.4 + Phase 2 Q9/Q10/Q13）。
 *
 * <p>幂等与复发要点：同一 {@code agent_run_id} 只允许一条出现记录（V49 唯一键）；
 * {@code RESOLVED}/{@code ARCHIVED} 缺口复发时，在未超 {@code OPEN} 上限的前提下自动重开为
 * {@code OPEN} 并清空 {@code resolved_article_id}/{@code archived_at}；{@code IGNORED} 保持静默。</p>
 */
@Repository
public class KnowledgeGapRepository {

    /** 缺口保留期（规格固定 90 天）。 */
    public static final Duration RETENTION = Duration.ofDays(90);

    public record GapRow(
            UUID id,
            String audience,
            String fingerprint,
            String sampleQuestionRedacted,
            String agentType,
            int occurrenceCount,
            Instant lastSeenAt,
            String status,
            UUID resolvedArticleId,
            String resolvedArticleTitle,
            Instant archivedAt,
            Instant createdAt) {
    }

    private final JdbcTemplate jdbc;

    public KnowledgeGapRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 串行化单小区内的缺口写入与重开上限校验（事务提交时自动释放）。 */
    public void lockCommunityGapWrites(UUID tenantId, UUID communityId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text), 2))",
                statement -> statement.setString(1, tenantId + ":" + communityId),
                resultSet -> {
                });
    }

    /** 该 Run 已记录的缺口 ID（重复重试直接返回，不再累加计数）。 */
    public Optional<UUID> findOccurrenceGapId(UUID tenantId, UUID communityId, UUID agentRunId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        List<UUID> ids = jdbc.queryForList("""
                SELECT gap_id FROM knowledge_gap_occurrence
                 WHERE tenant_id = ? AND community_id = ? AND agent_run_id = ?
                """, UUID.class, tenantId, communityId, agentRunId);
        return ids.stream().findFirst();
    }

    /**
     * 原子 upsert 缺口：既有指纹继续累加，新指纹仅在 {@code OPEN} 未达上限时插入；
     * {@code RESOLVED}/{@code ARCHIVED} 既有指纹复发且未达上限时自动重开为 {@code OPEN}，
     * {@code IGNORED} 保持静默。
     *
     * @return 缺口 ID；新指纹在满额时返回空（不新增，由调用方写运营告警）
     */
    public Optional<UUID> upsertGap(UUID tenantId, UUID communityId, String audience,
                                    String fingerprint, String sampleQuestion, String agentType,
                                    int maxOpenGaps) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        List<UUID> ids = jdbc.query("""
                INSERT INTO knowledge_gap
                    (id, tenant_id, community_id, audience, fingerprint, sample_question_redacted,
                     agent_type, occurrence_count, last_seen_at, status, created_at, updated_at)
                SELECT ?, ?, ?, ?, ?, ?, ?, 1, now(), 'OPEN', now(), now()
                 WHERE (SELECT count(*) FROM knowledge_gap g
                         WHERE g.tenant_id = ? AND g.community_id = ? AND g.status = 'OPEN') < ?
                    OR EXISTS (SELECT 1 FROM knowledge_gap e
                                WHERE e.tenant_id = ? AND e.community_id = ?
                                  AND e.audience = ? AND e.fingerprint = ?)
                ON CONFLICT (tenant_id, community_id, audience, fingerprint)
                DO UPDATE SET occurrence_count = knowledge_gap.occurrence_count + 1,
                              last_seen_at = now(),
                              updated_at = now(),
                              agent_type = EXCLUDED.agent_type,
                              sample_question_redacted = COALESCE(
                                  knowledge_gap.sample_question_redacted,
                                  EXCLUDED.sample_question_redacted),
                              status = CASE
                                  WHEN knowledge_gap.status IN ('RESOLVED', 'ARCHIVED')
                                   AND (SELECT count(*) FROM knowledge_gap g
                                         WHERE g.tenant_id = knowledge_gap.tenant_id
                                           AND g.community_id = knowledge_gap.community_id
                                           AND g.status = 'OPEN') < ?
                                  THEN 'OPEN'
                                  ELSE knowledge_gap.status
                              END,
                              resolved_article_id = CASE
                                  WHEN knowledge_gap.status IN ('RESOLVED', 'ARCHIVED')
                                   AND (SELECT count(*) FROM knowledge_gap g
                                         WHERE g.tenant_id = knowledge_gap.tenant_id
                                           AND g.community_id = knowledge_gap.community_id
                                           AND g.status = 'OPEN') < ?
                                  THEN NULL
                                  ELSE knowledge_gap.resolved_article_id
                              END,
                              archived_at = CASE
                                  WHEN knowledge_gap.status IN ('RESOLVED', 'ARCHIVED')
                                   AND (SELECT count(*) FROM knowledge_gap g
                                         WHERE g.tenant_id = knowledge_gap.tenant_id
                                           AND g.community_id = knowledge_gap.community_id
                                           AND g.status = 'OPEN') < ?
                                  THEN NULL
                                  ELSE knowledge_gap.archived_at
                              END
                RETURNING id
                """, (rs, rowNum) -> rs.getObject("id", UUID.class),
                UUID.randomUUID(), tenantId, communityId, audience, fingerprint, sampleQuestion,
                agentType,
                tenantId, communityId, maxOpenGaps,
                tenantId, communityId, audience, fingerprint,
                maxOpenGaps, maxOpenGaps, maxOpenGaps);
        return ids.stream().findFirst();
    }

    /** 写入每 Run 唯一的出现记录（唯一键兜底并发）。 */
    public void insertOccurrence(UUID tenantId, UUID communityId, UUID gapId, UUID agentRunId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.update("""
                INSERT INTO knowledge_gap_occurrence
                    (id, tenant_id, community_id, gap_id, agent_run_id, occurred_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (tenant_id, community_id, agent_run_id) DO NOTHING
                """, UUID.randomUUID(), tenantId, communityId, gapId, agentRunId);
    }

    /** 将超过保留期未再触发的 {@code OPEN} 缺口归档（每日维护任务）。 */
    public int archiveStaleOpenGaps(UUID tenantId, UUID communityId, int retentionDays) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_gap
                   SET status = 'ARCHIVED', archived_at = now(), updated_at = now()
                 WHERE tenant_id = ? AND community_id = ?
                   AND status = 'OPEN'
                   AND last_seen_at < now() - make_interval(days => ?)
                """, tenantId, communityId, retentionDays);
    }

    public int countOpenGaps(UUID tenantId, UUID communityId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM knowledge_gap
                 WHERE tenant_id = ? AND community_id = ? AND status = 'OPEN'
                """, Integer.class, tenantId, communityId);
        return count == null ? 0 : count;
    }

    public Optional<GapRow> findById(UUID tenantId, UUID communityId, UUID gapId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                SELECT g.id, g.audience, g.fingerprint, g.sample_question_redacted, g.agent_type,
                       g.occurrence_count, g.last_seen_at, g.status, g.resolved_article_id,
                       a.title AS resolved_article_title, g.archived_at, g.created_at
                  FROM knowledge_gap g
                  LEFT JOIN knowledge_article a
                    ON a.tenant_id = g.tenant_id AND a.community_id = g.community_id
                   AND a.id = g.resolved_article_id
                 WHERE g.tenant_id = ? AND g.community_id = ? AND g.id = ?
                """, (rs, rowNum) -> mapGap(rs), tenantId, communityId, gapId).stream().findFirst();
    }

    public List<GapRow> findByIds(UUID tenantId, UUID communityId, Collection<UUID> gapIds) {
        if (gapIds == null || gapIds.isEmpty()) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        UUID[] ids = gapIds.toArray(new UUID[0]);
        return jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT g.id, g.audience, g.fingerprint, g.sample_question_redacted, g.agent_type,
                           g.occurrence_count, g.last_seen_at, g.status, g.resolved_article_id,
                           a.title AS resolved_article_title, g.archived_at, g.created_at
                      FROM knowledge_gap g
                      LEFT JOIN knowledge_article a
                        ON a.tenant_id = g.tenant_id AND a.community_id = g.community_id
                       AND a.id = g.resolved_article_id
                     WHERE g.tenant_id = ? AND g.community_id = ? AND g.id = ANY(?)
                     ORDER BY g.occurrence_count DESC, g.last_seen_at DESC, g.id ASC
                    """);
            ps.setObject(1, tenantId);
            ps.setObject(2, communityId);
            ps.setArray(3, con.createArrayOf("uuid", ids));
            return ps;
        }, (rs, rowNum) -> mapGap(rs));
    }

    public long countGaps(UUID tenantId, UUID communityId, String status, String audience, String keyword) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        StringBuilder sql = new StringBuilder(
                "SELECT count(*) FROM knowledge_gap g WHERE g.tenant_id = ? AND g.community_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        args.add(communityId);
        appendFilters(sql, args, status, audience, keyword);
        Long total = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return total == null ? 0L : total;
    }

    public List<GapRow> listGaps(UUID tenantId, UUID communityId, String status, String audience,
                                 String keyword, long offset, int limit) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        StringBuilder sql = new StringBuilder("""
                SELECT g.id, g.audience, g.fingerprint, g.sample_question_redacted, g.agent_type,
                       g.occurrence_count, g.last_seen_at, g.status, g.resolved_article_id,
                       a.title AS resolved_article_title, g.archived_at, g.created_at
                  FROM knowledge_gap g
                  LEFT JOIN knowledge_article a
                    ON a.tenant_id = g.tenant_id AND a.community_id = g.community_id
                   AND a.id = g.resolved_article_id
                 WHERE g.tenant_id = ? AND g.community_id = ?
                """);
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        args.add(communityId);
        appendFilters(sql, args, status, audience, keyword);
        sql.append(" ORDER BY g.occurrence_count DESC, g.last_seen_at DESC, g.id ASC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (rs, rowNum) -> mapGap(rs), args.toArray());
    }

    public int markIgnored(UUID tenantId, UUID communityId, UUID gapId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_gap
                   SET status = 'IGNORED', updated_at = now()
                 WHERE tenant_id = ? AND community_id = ? AND id = ? AND status = 'OPEN'
                """, tenantId, communityId, gapId);
    }

    public int markReopened(UUID tenantId, UUID communityId, UUID gapId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_gap
                   SET status = 'OPEN', resolved_article_id = NULL, archived_at = NULL, updated_at = now()
                 WHERE tenant_id = ? AND community_id = ? AND id = ?
                   AND status IN ('IGNORED', 'RESOLVED', 'ARCHIVED')
                """, tenantId, communityId, gapId);
    }

    public int markResolved(UUID tenantId, UUID communityId, UUID gapId, UUID articleId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("""
                UPDATE knowledge_gap
                   SET status = 'RESOLVED', resolved_article_id = ?, archived_at = NULL, updated_at = now()
                 WHERE tenant_id = ? AND community_id = ? AND id = ?
                """, articleId, tenantId, communityId, gapId);
    }

    /** 发布事务内将指定集合中仍处于 OPEN 的缺口批量标为 RESOLVED，返回实际更新的缺口 ID。 */
    public List<UUID> resolveOpenByIds(UUID tenantId, UUID communityId,
                                       Collection<UUID> gapIds, UUID articleId) {
        if (gapIds == null || gapIds.isEmpty()) {
            return List.of();
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        UUID[] ids = gapIds.toArray(new UUID[0]);
        return jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    UPDATE knowledge_gap
                       SET status = 'RESOLVED', resolved_article_id = ?, archived_at = NULL, updated_at = now()
                     WHERE tenant_id = ? AND community_id = ? AND id = ANY(?) AND status = 'OPEN'
                     RETURNING id
                    """);
            ps.setObject(1, articleId);
            ps.setObject(2, tenantId);
            ps.setObject(3, communityId);
            ps.setArray(4, con.createArrayOf("uuid", ids));
            return ps;
        }, (rs, rowNum) -> rs.getObject("id", UUID.class));
    }

    /** V52：记录 GAP_TO_FAQ 作业与缺口的关联关系。 */
    public void insertCurationJobGaps(UUID tenantId, UUID communityId, UUID jobId, List<UUID> gapIds) {
        if (gapIds == null || gapIds.isEmpty()) {
            return;
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.batchUpdate("""
                        INSERT INTO knowledge_curation_job_gap
                            (tenant_id, community_id, curation_job_id, gap_id)
                        VALUES (?, ?, ?, ?)
                        ON CONFLICT (tenant_id, community_id, curation_job_id, gap_id) DO NOTHING
                        """,
                gapIds.stream().map(gapId -> new Object[]{tenantId, communityId, jobId, gapId}).toList());
    }

    /** 读取指定策展作业关联的全部缺口 ID。 */
    public List<UUID> findGapIdsByCurationJob(UUID tenantId, UUID communityId, UUID jobId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.queryForList("""
                SELECT gap_id FROM knowledge_curation_job_gap
                 WHERE tenant_id = ? AND community_id = ? AND curation_job_id = ?
                 ORDER BY created_at, gap_id
                """, UUID.class, tenantId, communityId, jobId);
    }

    /** 批量查询缺口关联的待审提案知识页（供 UI 展示「已有待审 FAQ 提案」角标）。 */
    public Map<UUID, List<UUID>> findPendingProposalArticleIds(
            UUID tenantId, UUID communityId, Collection<UUID> gapIds) {
        if (gapIds == null || gapIds.isEmpty()) {
            return Map.of();
        }
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        UUID[] ids = gapIds.toArray(new UUID[0]);
        Map<UUID, Set<UUID>> grouped = new LinkedHashMap<>();
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT jg.gap_id, v.article_id
                      FROM knowledge_curation_job_gap jg
                      JOIN knowledge_article_version v
                        ON v.tenant_id = jg.tenant_id AND v.community_id = jg.community_id
                       AND v.curation_job_id = jg.curation_job_id
                     WHERE jg.tenant_id = ? AND jg.community_id = ?
                       AND jg.gap_id = ANY(?)
                       AND v.status = 'IN_REVIEW'
                     ORDER BY jg.gap_id, v.created_at DESC
                    """);
            ps.setObject(1, tenantId);
            ps.setObject(2, communityId);
            ps.setArray(3, con.createArrayOf("uuid", ids));
            return ps;
        }, rs -> {
            UUID gapId = rs.getObject("gap_id", UUID.class);
            UUID articleId = rs.getObject("article_id", UUID.class);
            grouped.computeIfAbsent(gapId, ignored -> new LinkedHashSet<>()).add(articleId);
        });
        Map<UUID, List<UUID>> result = new LinkedHashMap<>();
        grouped.forEach((gapId, articleSet) -> result.put(gapId, List.copyOf(articleSet)));
        return result;
    }

    private static void appendFilters(StringBuilder sql, List<Object> args,
                                      String status, String audience, String keyword) {
        if (status != null) {
            sql.append(" AND g.status = ?");
            args.add(status);
        }
        if (audience != null) {
            sql.append(" AND g.audience = ?");
            args.add(audience);
        }
        if (keyword != null && !keyword.isBlank()) {
            String escaped = keyword.trim()
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            sql.append(" AND g.sample_question_redacted ILIKE ? ESCAPE '\\'");
            args.add("%" + escaped + "%");
        }
    }

    private static GapRow mapGap(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new GapRow(
                rs.getObject("id", UUID.class),
                rs.getString("audience"),
                rs.getString("fingerprint"),
                rs.getString("sample_question_redacted"),
                rs.getString("agent_type"),
                rs.getInt("occurrence_count"),
                instant(rs.getTimestamp("last_seen_at")),
                rs.getString("status"),
                rs.getObject("resolved_article_id", UUID.class),
                rs.getString("resolved_article_title"),
                instant(rs.getTimestamp("archived_at")),
                instant(rs.getTimestamp("created_at")));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
