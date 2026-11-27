package com.propertyagent.server.knowledge.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 知识缺口写入与维护仓库（P018 §5.2.4）。
 *
 * <p>幂等要点：同一 {@code agent_run_id} 只允许一条出现记录（V49 唯一键），
 * 因此在写缺口前先用事务级 advisory lock 串行化同一 Run 的并发重试，再按
 * 「出现记录 → 缺口计数」顺序写入，避免并发交错把 {@code occurrence_count} 加两次。</p>
 */
@Repository
public class KnowledgeGapRepository {

    /** 缺口保留期（规格固定 90 天）。 */
    public static final Duration RETENTION = Duration.ofDays(90);

    private final JdbcTemplate jdbc;

    public KnowledgeGapRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 串行化单小区内的缺口写入（事务提交时自动释放）。
     *
     * <p>同时覆盖两类竞态：同一 Run 的并发重试（出现记录幂等）与不同 Run 在
     * {@code OPEN} 达上限临界点并发插入不同指纹（200 条上限不越界）。缺口写入量级仅
     * 限于无命中转人工，按小区串行不影响在线问答。</p>
     */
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
     * 原子 upsert 缺口：既有指纹继续累加，新指纹仅在 {@code OPEN} 未达上限时插入。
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
                                  EXCLUDED.sample_question_redacted)
                RETURNING id
                """, (rs, rowNum) -> rs.getObject("id", UUID.class),
                UUID.randomUUID(), tenantId, communityId, audience, fingerprint, sampleQuestion,
                agentType,
                tenantId, communityId, maxOpenGaps,
                tenantId, communityId, audience, fingerprint);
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

    /**
     * 将超过保留期未再触发的 {@code OPEN} 缺口归档（每日维护任务）。
     *
     * <p>保留期以数据库时间为基准计算，避免应用与数据库时区差异。</p>
     */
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
}
