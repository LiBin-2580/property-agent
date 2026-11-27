package com.propertyagent.server.knowledge.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 策展作业队列仓库（P018 §6.2）。
 *
 * <p>JdbcTemplate + 显式双域 GUC；claim 使用 {@code FOR UPDATE SKIP LOCKED}，
 * 租约 90 秒由 Worker 每分块续约，过期满租约由维护任务标失败。</p>
 */
@Repository
public class KnowledgeCurationJobRepository {

    private static final String COLUMNS = """
            id, tenant_id, community_id, idem_key, job_type, status, source_type, source_id,
            model_id, model_config_revision, prompt_version, proposal_summary_json::text AS proposal_summary_json,
            error_code, claim_token, claim_expires_at, created_by, created_at, updated_at,
            started_at, finished_at, request_hash, request_json::text AS request_json
            """;

    private static final RowMapper<JobRow> ROW_MAPPER =
            KnowledgeCurationJobRepository::map;

    private final JdbcTemplate jdbc;

    public KnowledgeCurationJobRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<JobRow> findByIdemKey(UUID tenantId, UUID communityId, String idemKey) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_curation_job "
                        + "WHERE tenant_id = ? AND community_id = ? AND idem_key = ?",
                ROW_MAPPER, tenantId, communityId, idemKey).stream().findFirst();
    }

    public Optional<JobRow> findById(UUID tenantId, UUID communityId, UUID jobId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_curation_job "
                        + "WHERE tenant_id = ? AND community_id = ? AND id = ?",
                ROW_MAPPER, tenantId, communityId, jobId).stream().findFirst();
    }

    /** 读取某条已落库提案的建议受众（审核时的 I9 二次确认依据）。 */
    public Optional<String> suggestedAudience(UUID tenantId, UUID communityId, UUID jobId,
                                              UUID revisionId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                        SELECT p->>'suggestedAudience'
                          FROM knowledge_curation_job j
                          CROSS JOIN LATERAL jsonb_array_elements(
                              COALESCE(j.proposal_summary_json->'proposals', '[]'::jsonb)) p
                         WHERE j.tenant_id = ? AND j.community_id = ? AND j.id = ?
                           AND p->>'revisionId' = ?
                         LIMIT 1
                        """,
                (rs, rowNum) -> rs.getString(1), tenantId, communityId, jobId, revisionId.toString())
                .stream().findFirst();
    }

    public int insert(JobRow job) {
        KnowledgeJdbcScope.activate(jdbc, job.tenantId(), job.communityId());
        return jdbc.update("INSERT INTO knowledge_curation_job "
                        + "(id, tenant_id, community_id, idem_key, job_type, status, source_type, "
                        + "source_id, request_hash, request_json, proposal_summary_json, created_by, "
                        + "created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'QUEUED', ?, ?, ?, ?::jsonb, '{}'::jsonb, ?, now(), now()) "
                        + "ON CONFLICT (tenant_id, community_id, idem_key) DO NOTHING",
                job.id(), job.tenantId(), job.communityId(), job.idemKey(), job.jobType(),
                job.sourceType(), job.sourceId(), job.requestHash(), job.requestJson(), job.createdBy());
    }

    public long countCreatedToday(UUID tenantId, UUID communityId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        Long count = jdbc.queryForObject("SELECT count(*) FROM knowledge_curation_job "
                        + "WHERE tenant_id = ? AND community_id = ? "
                        + "AND created_at >= date_trunc('day', clock_timestamp())",
                Long.class, tenantId, communityId);
        return count == null ? 0 : count;
    }

    /**
     * 日额度检查与创建串行化：同一小区的并发受理在事务内取 advisory lock，
     * 防止两个请求同时看到 19/20 而双写超限。
     */
    public void lockDailyQuota(UUID tenantId, UUID communityId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(?)::bigint)",
                Object.class, tenantId + ":" + communityId + ":curation-daily");
    }

    /** 抢占一条 QUEUED 作业；无作业返回空。 */
    public Optional<JobRow> claimNext(UUID tenantId, UUID communityId, UUID claimToken) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("""
                        UPDATE knowledge_curation_job
                           SET status = 'RUNNING',
                               claim_token = ?,
                               claim_expires_at = clock_timestamp() + INTERVAL '90 seconds',
                               started_at = COALESCE(started_at, clock_timestamp()),
                               updated_at = clock_timestamp()
                         WHERE id = (
                               SELECT id FROM knowledge_curation_job
                                WHERE tenant_id = ? AND community_id = ? AND status = 'QUEUED'
                                ORDER BY created_at
                                FOR UPDATE SKIP LOCKED
                                LIMIT 1)
                        RETURNING
                        """ + COLUMNS,
                ROW_MAPPER, claimToken, tenantId, communityId).stream().findFirst();
    }

    public int renewLease(UUID tenantId, UUID communityId, UUID jobId, UUID claimToken) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("UPDATE knowledge_curation_job "
                        + "SET claim_expires_at = clock_timestamp() + INTERVAL '90 seconds', "
                        + "updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND community_id = ? AND id = ? AND claim_token = ? "
                        + "AND status = 'RUNNING'",
                tenantId, communityId, jobId, claimToken);
    }

    public int markFailed(UUID tenantId, UUID communityId, UUID jobId, UUID claimToken,
                          String errorCode) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("UPDATE knowledge_curation_job "
                        + "SET status = 'FAILED', error_code = ?, finished_at = clock_timestamp(), "
                        + "claim_token = NULL, claim_expires_at = NULL, updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND community_id = ? AND id = ? AND claim_token = ? "
                        + "AND status = 'RUNNING'",
                errorCode, tenantId, communityId, jobId, claimToken);
    }

    public int markSucceeded(UUID tenantId, UUID communityId, UUID jobId, UUID claimToken,
                             String modelId, String promptVersion, String summaryJson) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("UPDATE knowledge_curation_job "
                        + "SET status = 'SUCCEEDED', model_id = ?, prompt_version = ?, "
                        + "proposal_summary_json = ?::jsonb, error_code = NULL, "
                        + "finished_at = clock_timestamp(), claim_token = NULL, "
                        + "claim_expires_at = NULL, updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND community_id = ? AND id = ? AND claim_token = ? "
                        + "AND status = 'RUNNING'",
                modelId, promptVersion, summaryJson, tenantId, communityId, jobId, claimToken);
    }

    /** 进程崩溃或租约耗尽：过期 RUNNING 只能安全标失败，绝不重复派发。 */
    public int expireLeases(UUID tenantId, UUID communityId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("UPDATE knowledge_curation_job "
                        + "SET status = 'FAILED', error_code = 'CURATION_LEASE_EXPIRED', "
                        + "finished_at = clock_timestamp(), claim_token = NULL, "
                        + "claim_expires_at = NULL, updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND community_id = ? AND status = 'RUNNING' "
                        + "AND claim_expires_at < clock_timestamp()",
                tenantId, communityId);
    }

    private static JobRow map(ResultSet rs, int rowNum) throws SQLException {
        Timestamp claimExpires = rs.getTimestamp("claim_expires_at");
        return new JobRow(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("community_id", UUID.class),
                rs.getString("idem_key"),
                rs.getString("job_type"),
                rs.getString("status"),
                rs.getString("source_type"),
                rs.getObject("source_id", UUID.class),
                rs.getString("model_id"),
                rs.getObject("model_config_revision", Long.class),
                rs.getString("prompt_version"),
                rs.getString("proposal_summary_json"),
                rs.getString("error_code"),
                rs.getObject("claim_token", UUID.class),
                claimExpires == null ? null : claimExpires.toInstant(),
                rs.getObject("created_by", UUID.class),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")),
                instant(rs.getTimestamp("started_at")),
                instant(rs.getTimestamp("finished_at")),
                rs.getString("request_hash"),
                rs.getString("request_json"));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    /** 作业行；{@code proposalSummaryJson}/{@code requestJson} 为 JSON 文本。 */
    public record JobRow(UUID id, UUID tenantId, UUID communityId, String idemKey, String jobType,
                         String status, String sourceType, UUID sourceId, String modelId,
                         Long modelConfigRevision, String promptVersion, String proposalSummaryJson,
                         String errorCode, UUID claimToken, Instant claimExpiresAt, UUID createdBy,
                         Instant createdAt, Instant updatedAt, Instant startedAt, Instant finishedAt,
                         String requestHash, String requestJson) {
    }
}
