package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P018 V50：V49 之后仍写入旧 V30 表的历史行必须补齐 1:N 新表与链接。
 */
@Testcontainers(disabledWithoutDocker = true)
class KnowledgeSourceDocumentBackfillMigrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @Test
    void v50BackfillsRowsAddedAfterV49WithoutDuplicating() throws SQLException {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                        POSTGRES.getPassword())
                .locations("classpath:db/migration").target("49").load().migrate();

        UUID articleId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        try (Connection conn = DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword())) {
            insertArticle(conn, articleId);
            insertLegacySource(conn, articleId, sourceId, claimToken);
        }

        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                        POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();

        try (Connection conn = DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword())) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT count(*) FROM knowledge_source_document WHERE id = ?")) {
                ps.setObject(1, sourceId);
                try (ResultSet rows = ps.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1), "V49 后历史导入行必须回填新来源表");
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT count(*) FROM knowledge_article_source_link "
                            + "WHERE source_document_id = ? AND article_id = ?")) {
                ps.setObject(1, sourceId);
                ps.setObject(2, articleId);
                try (ResultSet rows = ps.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1), "历史来源必须建立 1:N 链接");
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT import_claim_token, extracted_text, cleanup_status "
                            + "FROM knowledge_source_document WHERE id = ?")) {
                ps.setObject(1, sourceId);
                try (ResultSet rows = ps.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(claimToken, rows.getObject(1, UUID.class));
                    assertNull(rows.getString(2), "历史行无安全解析正文，保持 NULL");
                    assertEquals("PENDING", rows.getString(3));
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT count(*) FROM information_schema.columns "
                            + "WHERE table_name = 'knowledge_curation_job' "
                            + "AND column_name IN ('request_hash', 'request_json')")) {
                try (ResultSet rows = ps.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(2, rows.getInt(1), "V51 必须补齐策展请求快照列");
                }
            }
        }
    }

    private static void insertArticle(Connection conn, UUID articleId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO knowledge_article (id, tenant_id, community_id, slug, title, content) "
                        + "VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, articleId);
            ps.setObject(2, UUID.fromString(TENANT));
            ps.setObject(3, UUID.fromString(COMMUNITY));
            ps.setString(4, "page-" + articleId.toString().replace("-", "").substring(0, 12));
            ps.setString(5, "V50 回填测试");
            ps.setString(6, "正文");
            ps.executeUpdate();
        }
    }

    private static void insertLegacySource(Connection conn, UUID articleId, UUID sourceId,
                                           UUID claimToken) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO knowledge_article_source (id, tenant_id, community_id, article_id, "
                        + "import_claim_token, source_format, file_sha256, file_size_bytes, object_key, "
                        + "imported_by, imported_at, original_expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setObject(1, sourceId);
            ps.setObject(2, UUID.fromString(TENANT));
            ps.setObject(3, UUID.fromString(COMMUNITY));
            ps.setObject(4, articleId);
            ps.setObject(5, claimToken);
            ps.setString(6, "pdf");
            ps.setString(7, "a".repeat(64));
            ps.setLong(8, 1024L);
            ps.setString(9, "knowledge-import/" + TENANT + "/" + COMMUNITY + "/" + UUID.randomUUID());
            ps.setObject(10, UUID.randomUUID());
            ps.setTimestamp(11, Timestamp.from(Instant.now()));
            ps.setTimestamp(12, Timestamp.from(Instant.now().plusSeconds(90L * 24 * 3600)));
            ps.executeUpdate();
        }
    }
}
