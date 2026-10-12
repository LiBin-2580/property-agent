package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.application.DocumentImportCredential;
import com.propertyagent.server.knowledge.application.DocumentImportCompensationCandidate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 本功能凭据/来源 SQL；事务及可信双域 GUC 由应用服务显式管理。 */
@Repository
public class DocumentImportCredentialRepository {

    private static final String COLUMNS = "tenant_id, idem_key, community_id, actor_id, request_hash, status, "
            + "object_key, object_pending, claim_token, claim_expires_at, pending_since, response::text AS response, "
            + "expires_at, updated_at, claim_expires_at > clock_timestamp() AS claim_active, "
            + "expires_at > clock_timestamp() AS retention_active";

    private static final RowMapper<DocumentImportCredential> ROW_MAPPER =
            DocumentImportCredentialRepository::mapCredential;

    private final JdbcTemplate jdbc;

    public DocumentImportCredentialRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<DocumentImportCredential> tryClaim(UUID tenantId, UUID communityId, UUID actorId,
                                                        String physicalKey, String requestHash,
                                                        UUID claimToken, String objectKey) {
        String sql = "INSERT INTO knowledge_import_credential (tenant_id, idem_key, community_id, actor_id, "
                + "request_hash, status, object_key, object_pending, claim_token, claim_expires_at, pending_since, "
                + "response, expires_at, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, 'PROCESSING', ?, FALSE, ?, clock_timestamp() + INTERVAL '60 seconds', "
                + "NULL, NULL, clock_timestamp() + INTERVAL '24 hours', clock_timestamp(), clock_timestamp()) "
                + "ON CONFLICT (tenant_id, idem_key) DO UPDATE SET community_id = EXCLUDED.community_id, "
                + "actor_id = EXCLUDED.actor_id, request_hash = EXCLUDED.request_hash, status = 'PROCESSING', "
                + "object_key = EXCLUDED.object_key, object_pending = FALSE, claim_token = EXCLUDED.claim_token, "
                + "claim_expires_at = clock_timestamp() + INTERVAL '60 seconds', pending_since = NULL, response = NULL, "
                + "expires_at = clock_timestamp() + INTERVAL '24 hours', updated_at = clock_timestamp() "
                + "WHERE ((knowledge_import_credential.status = 'PROCESSING' "
                + "AND knowledge_import_credential.claim_expires_at <= clock_timestamp() "
                + "AND knowledge_import_credential.object_pending = FALSE) "
                + "OR (knowledge_import_credential.status IN ('COMPLETED', 'FAILED') "
                + "AND knowledge_import_credential.expires_at <= clock_timestamp() "
                + "AND knowledge_import_credential.object_pending = FALSE)) "
                + "AND knowledge_import_credential.request_hash = EXCLUDED.request_hash "
                + "RETURNING " + COLUMNS;
        List<DocumentImportCredential> rows = jdbc.query(sql, ROW_MAPPER, tenantId, physicalKey, communityId,
                actorId, requestHash, objectKey, claimToken);
        return rows.stream().findFirst();
    }

    public Optional<DocumentImportCredential> findForUpdate(UUID tenantId, String physicalKey) {
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_import_credential "
                        + "WHERE tenant_id = ? AND idem_key = ? FOR UPDATE",
                ROW_MAPPER, tenantId, physicalKey).stream().findFirst();
    }

    public Optional<DocumentImportCredential> find(UUID tenantId, String physicalKey) {
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_import_credential "
                        + "WHERE tenant_id = ? AND idem_key = ?",
                ROW_MAPPER, tenantId, physicalKey).stream().findFirst();
    }

    public int markObjectPending(UUID tenantId, String physicalKey, UUID claimToken) {
        return jdbc.update("UPDATE knowledge_import_credential SET object_pending = TRUE, "
                        + "pending_since = COALESCE(pending_since, clock_timestamp()), updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND idem_key = ? AND claim_token = ? "
                        + "AND status = 'PROCESSING' AND object_pending = FALSE",
                tenantId, physicalKey, claimToken);
    }

    public int markFailure(UUID tenantId, String physicalKey, UUID claimToken,
                           boolean objectPending, String responseJson) {
        return jdbc.update("UPDATE knowledge_import_credential SET status = 'FAILED', response = ?::jsonb, "
                        + "updated_at = clock_timestamp() WHERE tenant_id = ? AND idem_key = ? "
                        + "AND claim_token = ? AND status = 'PROCESSING' AND object_pending = ?",
                responseJson, tenantId, physicalKey, claimToken, objectPending);
    }

    public int markCompleted(UUID tenantId, String physicalKey, UUID claimToken, String responseJson) {
        return jdbc.update("UPDATE knowledge_import_credential SET status = 'COMPLETED', object_pending = FALSE, "
                        + "pending_since = NULL, response = ?::jsonb, updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND idem_key = ? AND claim_token = ? "
                        + "AND status = 'PROCESSING' AND object_pending = TRUE",
                responseJson, tenantId, physicalKey, claimToken);
    }

    public List<DocumentImportCredential> findReconciliationCandidates(UUID tenantId, UUID communityId,
                                                                        int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM knowledge_import_credential "
                        + "WHERE tenant_id = ? AND community_id = ? AND status = 'PROCESSING' "
                        + "AND claim_expires_at <= clock_timestamp() ORDER BY claim_expires_at "
                        + "LIMIT ?", ROW_MAPPER, tenantId, communityId, limit);
    }

    public int reconcileInterrupted(UUID tenantId, UUID communityId, String physicalKey, UUID claimToken,
                                    String responseJson) {
        return jdbc.update("UPDATE knowledge_import_credential SET status = 'FAILED', response = ?::jsonb, "
                        + "updated_at = clock_timestamp() WHERE tenant_id = ? AND community_id = ? "
                        + "AND idem_key = ? AND claim_token = ? AND status = 'PROCESSING' "
                        + "AND claim_expires_at <= clock_timestamp()",
                responseJson, tenantId, communityId, physicalKey, claimToken);
    }

    public List<DocumentImportCompensationCandidate> findCompensationCandidates(
            UUID tenantId, UUID communityId, int limit) {
        return jdbc.query("SELECT tenant_id, community_id, idem_key, claim_token, object_key, pending_since "
                        + "FROM knowledge_import_credential WHERE tenant_id = ? AND community_id = ? "
                        + "AND status = 'FAILED' AND object_pending = TRUE "
                        + "AND pending_since <= clock_timestamp() - INTERVAL '120 seconds' "
                        + "AND updated_at <= clock_timestamp() - INTERVAL '60 seconds' "
                        + "ORDER BY pending_since LIMIT ?", (rs, rowNum) -> new DocumentImportCompensationCandidate(
                        rs.getObject("tenant_id", UUID.class), rs.getObject("community_id", UUID.class),
                        rs.getString("idem_key"), rs.getObject("claim_token", UUID.class),
                        rs.getString("object_key"), instant(rs.getTimestamp("pending_since"))),
                tenantId, communityId, limit);
    }

    public int clearPendingAfterDelete(DocumentImportCompensationCandidate candidate) {
        return jdbc.update("UPDATE knowledge_import_credential SET object_pending = FALSE, pending_since = NULL, "
                        + "updated_at = clock_timestamp() WHERE tenant_id = ? AND community_id = ? "
                        + "AND idem_key = ? AND claim_token = ? AND status = 'FAILED' AND object_pending = TRUE "
                        + "AND pending_since <= clock_timestamp() - INTERVAL '120 seconds'",
                candidate.tenantId(), candidate.communityId(), candidate.physicalKey(), candidate.claimToken());
    }

    public int deferCompensation(DocumentImportCompensationCandidate candidate) {
        return jdbc.update("UPDATE knowledge_import_credential SET updated_at = clock_timestamp() "
                        + "WHERE tenant_id = ? AND community_id = ? AND idem_key = ? AND claim_token = ? "
                        + "AND status = 'FAILED' AND object_pending = TRUE",
                candidate.tenantId(), candidate.communityId(), candidate.physicalKey(), candidate.claimToken());
    }

    public int deleteExpiredCredentials(UUID tenantId, UUID communityId, int limit) {
        return jdbc.update("DELETE FROM knowledge_import_credential WHERE (tenant_id, idem_key) IN ("
                        + "SELECT tenant_id, idem_key FROM knowledge_import_credential WHERE tenant_id = ? "
                        + "AND community_id = ? AND status IN ('COMPLETED', 'FAILED') AND object_pending = FALSE "
                        + "AND expires_at <= clock_timestamp() ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED)",
                tenantId, communityId, limit);
    }

    public List<OriginalCleanupCandidate> findExpiredOriginals(UUID tenantId, UUID communityId, int limit) {
        return jdbc.query("SELECT id, tenant_id, community_id, object_key, cleanup_attempts "
                        + "FROM knowledge_article_source WHERE tenant_id = ? AND community_id = ? "
                        + "AND cleanup_status = 'PENDING' AND original_expires_at <= clock_timestamp() "
                        + "AND (cleanup_next_attempt_at IS NULL OR cleanup_next_attempt_at <= clock_timestamp()) "
                        + "ORDER BY original_expires_at LIMIT ?", (rs, rowNum) -> new OriginalCleanupCandidate(
                        rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                        rs.getObject("community_id", UUID.class), rs.getString("object_key"),
                        rs.getInt("cleanup_attempts")), tenantId, communityId, limit);
    }

    public int markOriginalDeleted(OriginalCleanupCandidate candidate) {
        return jdbc.update("UPDATE knowledge_article_source SET cleanup_status = 'DELETED', "
                        + "cleanup_next_attempt_at = NULL, updated_at = clock_timestamp() "
                        + "WHERE id = ? AND tenant_id = ? AND community_id = ? AND cleanup_status = 'PENDING'",
                candidate.sourceId(), candidate.tenantId(), candidate.communityId());
    }

    public int recordOriginalCleanupFailure(OriginalCleanupCandidate candidate) {
        return jdbc.update("UPDATE knowledge_article_source SET cleanup_attempts = cleanup_attempts + 1, "
                        + "cleanup_next_attempt_at = clock_timestamp() + make_interval(secs => "
                        + "LEAST(86400, 60 * power(2, LEAST(cleanup_attempts, 10))::int)), "
                        + "updated_at = clock_timestamp() WHERE id = ? AND tenant_id = ? AND community_id = ? "
                        + "AND cleanup_status = 'PENDING'",
                candidate.sourceId(), candidate.tenantId(), candidate.communityId());
    }

    public record OriginalCleanupCandidate(UUID sourceId, UUID tenantId, UUID communityId,
                                           String objectKey, int attempts) { }

    public boolean successSourceVisible(UUID tenantId, UUID communityId, UUID articleId, UUID claimToken) {
        Boolean found = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM knowledge_article_source s "
                        + "JOIN knowledge_article a ON a.id = s.article_id AND a.tenant_id = s.tenant_id "
                        + "AND a.community_id = s.community_id WHERE s.tenant_id = ? AND s.community_id = ? "
                        + "AND s.article_id = ? AND s.import_claim_token = ?)",
                Boolean.class, tenantId, communityId, articleId, claimToken);
        return Boolean.TRUE.equals(found);
    }

    public void insertSource(UUID sourceId, UUID tenantId, UUID communityId, UUID articleId,
                             UUID claimToken, String sourceFormat, String fileSha256, long fileSize,
                             String objectKey, UUID importedBy, Instant importedAt, Instant originalExpiresAt) {
        jdbc.update("INSERT INTO knowledge_article_source (id, tenant_id, community_id, article_id, "
                        + "import_claim_token, source_format, file_sha256, file_size_bytes, object_key, "
                        + "imported_by, imported_at, original_expires_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                sourceId, tenantId, communityId, articleId, claimToken, sourceFormat, fileSha256, fileSize,
                objectKey, importedBy, java.sql.Timestamp.from(importedAt),
                java.sql.Timestamp.from(originalExpiresAt));
    }

    private static DocumentImportCredential mapCredential(ResultSet rs, int rowNum) throws SQLException {
        return new DocumentImportCredential(
                rs.getObject("tenant_id", UUID.class), rs.getString("idem_key"),
                rs.getObject("community_id", UUID.class), rs.getObject("actor_id", UUID.class),
                rs.getString("request_hash"), rs.getString("status"), rs.getString("object_key"),
                rs.getBoolean("object_pending"), rs.getObject("claim_token", UUID.class),
                instant(rs.getTimestamp("claim_expires_at")), instant(rs.getTimestamp("pending_since")),
                rs.getString("response"), instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("updated_at")), rs.getBoolean("claim_active"),
                rs.getBoolean("retention_active"));
    }

    private static Instant instant(java.sql.Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
