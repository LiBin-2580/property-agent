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
                        + "FROM knowledge_source_document WHERE tenant_id = ? AND community_id = ? "
                        + "AND cleanup_status = 'PENDING' AND original_expires_at <= clock_timestamp() "
                        + "AND (cleanup_next_attempt_at IS NULL OR cleanup_next_attempt_at <= clock_timestamp()) "
                        + "ORDER BY original_expires_at LIMIT ?", (rs, rowNum) -> new OriginalCleanupCandidate(
                        rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                        rs.getObject("community_id", UUID.class), rs.getString("object_key"),
                        rs.getInt("cleanup_attempts")), tenantId, communityId, limit);
    }

    /**
     * 90 天原件清理单一归口：同一事务删除 MinIO 对象后置 DELETED，并清空
     * {@code extracted_text}；引用永久保留 source_ref_text/locator/quote。
     */
    public int markOriginalDeleted(OriginalCleanupCandidate candidate) {
        return jdbc.update("UPDATE knowledge_source_document SET cleanup_status = 'DELETED', "
                        + "extracted_text = NULL, cleanup_next_attempt_at = NULL, updated_at = clock_timestamp() "
                        + "WHERE id = ? AND tenant_id = ? AND community_id = ? AND cleanup_status = 'PENDING'",
                candidate.sourceId(), candidate.tenantId(), candidate.communityId());
    }

    public int recordOriginalCleanupFailure(OriginalCleanupCandidate candidate) {
        return jdbc.update("UPDATE knowledge_source_document SET cleanup_attempts = cleanup_attempts + 1, "
                        + "cleanup_next_attempt_at = clock_timestamp() + make_interval(secs => "
                        + "LEAST(86400, 60 * power(2, LEAST(cleanup_attempts, 10))::int)), "
                        + "updated_at = clock_timestamp() WHERE id = ? AND tenant_id = ? AND community_id = ? "
                        + "AND cleanup_status = 'PENDING'",
                candidate.sourceId(), candidate.tenantId(), candidate.communityId());
    }

    public record OriginalCleanupCandidate(UUID sourceId, UUID tenantId, UUID communityId,
                                           String objectKey, int attempts) { }

    /** 来源文档快照；{@code extractedText} 在 90 天清理后为 NULL。 */
    public record SourceDocument(UUID id, String sourceFormat, String extractedText,
                                 String cleanupStatus, Instant importedAt) { }

    /** 成功重放可见性：来源文档仍在本域且仍由本次 claim 代次创建，并经 1:N 链接触达目标知识页。 */
    public boolean successSourceVisible(UUID tenantId, UUID communityId, UUID articleId, UUID claimToken) {
        Boolean found = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM knowledge_source_document d "
                        + "JOIN knowledge_article_source_link l ON l.tenant_id = d.tenant_id "
                        + "AND l.community_id = d.community_id AND l.source_document_id = d.id "
                        + "JOIN knowledge_article a ON a.id = l.article_id AND a.tenant_id = l.tenant_id "
                        + "AND a.community_id = l.community_id WHERE d.tenant_id = ? AND d.community_id = ? "
                        + "AND l.article_id = ? AND d.import_claim_token = ?)",
                Boolean.class, tenantId, communityId, articleId, claimToken);
        return Boolean.TRUE.equals(found);
    }

    /** 待编译来源重放可见性：仅按来源文档自身校验本域与 claim 代次。 */
    public boolean successSourceDocumentVisible(UUID tenantId, UUID communityId, UUID sourceDocumentId,
                                                UUID claimToken) {
        Boolean found = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM knowledge_source_document "
                        + "WHERE tenant_id = ? AND community_id = ? AND id = ? AND import_claim_token = ?)",
                Boolean.class, tenantId, communityId, sourceDocumentId, claimToken);
        return Boolean.TRUE.equals(found);
    }

    /** 读取来源文档（策展作业受理/Worker 校验正文是否仍可用）。 */
    public Optional<SourceDocument> findSourceDocument(UUID tenantId, UUID communityId,
                                                       UUID sourceDocumentId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.query("SELECT id, source_format, extracted_text, cleanup_status, imported_at "
                        + "FROM knowledge_source_document WHERE tenant_id = ? AND community_id = ? AND id = ?",
                (rs, rowNum) -> new SourceDocument(
                        rs.getObject("id", UUID.class),
                        rs.getString("source_format"),
                        rs.getString("extracted_text"),
                        rs.getString("cleanup_status"),
                        instant(rs.getTimestamp("imported_at"))),
                tenantId, communityId, sourceDocumentId).stream().findFirst();
    }

    /** COMPILE_TEXT/ENRICH_LEGACY 的文本快照：无原件、无需 90 天清理。 */
    public void insertTextSourceDocument(UUID sourceId, UUID tenantId, UUID communityId, String text,
                                         UUID importedBy, Instant importedAt) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        jdbc.update("INSERT INTO knowledge_source_document "
                        + "(id, tenant_id, community_id, source_format, extracted_text, imported_by, "
                        + "imported_at, cleanup_status) "
                        + "VALUES (?, ?, ?, 'text', ?, ?, ?, 'NOT_APPLICABLE')",
                sourceId, tenantId, communityId, text, importedBy,
                java.sql.Timestamp.from(importedAt));
    }

    /** 幂等竞争失败时清理本事务刚建的文本快照，避免产生孤儿来源。 */
    public int deleteTextSourceDocument(UUID tenantId, UUID communityId, UUID sourceId) {
        KnowledgeJdbcScope.activate(jdbc, tenantId, communityId);
        return jdbc.update("DELETE FROM knowledge_source_document "
                        + "WHERE tenant_id = ? AND community_id = ? AND id = ? "
                        + "AND source_format = 'text' AND cleanup_status = 'NOT_APPLICABLE'",
                tenantId, communityId, sourceId);
    }

    /** 写入 V30 单一来源权威表（PDF/DOCX 导入与待编译来源共用）。 */
    public void insertSourceDocument(UUID sourceId, UUID tenantId, UUID communityId, UUID claimToken,
                                     String sourceFormat, String fileSha256, long fileSize, String objectKey,
                                     String extractedText, UUID importedBy, Instant importedAt,
                                     Instant originalExpiresAt) {
        jdbc.update("INSERT INTO knowledge_source_document (id, tenant_id, community_id, import_claim_token, "
                        + "source_format, file_sha256, file_size_bytes, object_key, extracted_text, imported_by, "
                        + "imported_at, original_expires_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                sourceId, tenantId, communityId, claimToken, sourceFormat, fileSha256, fileSize, objectKey,
                extractedText, importedBy, java.sql.Timestamp.from(importedAt),
                java.sql.Timestamp.from(originalExpiresAt));
    }

    /** 1:N 来源链接；同一来源可服务多篇知识页。 */
    public void linkSourceToArticle(UUID tenantId, UUID communityId, UUID sourceDocumentId, UUID articleId,
                                    Instant createdAt) {
        jdbc.update("INSERT INTO knowledge_article_source_link "
                        + "(tenant_id, community_id, source_document_id, article_id, locator_hint, created_at) "
                        + "VALUES (?, ?, ?, ?, NULL, ?)",
                tenantId, communityId, sourceDocumentId, articleId, java.sql.Timestamp.from(createdAt));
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
