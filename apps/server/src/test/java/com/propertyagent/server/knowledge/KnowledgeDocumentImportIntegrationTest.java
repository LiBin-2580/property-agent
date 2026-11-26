package com.propertyagent.server.knowledge;

import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import jakarta.servlet.http.Cookie;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import com.propertyagent.server.knowledge.application.DocumentImportActivityRegistry;
import com.propertyagent.server.knowledge.application.DocumentImportKeyCodec;
import com.propertyagent.server.knowledge.application.DocumentImportMaintenanceService;
import com.propertyagent.server.knowledge.application.DocumentImportObjectStorage;
import com.propertyagent.server.shared.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.UUID;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 真实 PostgreSQL + MinIO 的 M2 导入端到端定向测试。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class KnowledgeDocumentImportIntegrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";
    private static final String MINIO_USER = "minioadmin";
    private static final String MINIO_PASSWORD = "minioadmin";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @Container
    // Bitnami/Broadcom 归档包固定到 manifest digest；其 MinIO 二进制报告与原测试版本相同的 release/commit。
    static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse("bitnamilegacy/minio:2024.12.18-debian-12-r0@sha256:cce234b4381a169d80836584d966bb5c82365e5f7f0becfcf2d1cf8c57be754b"))
            .withEnv("MINIO_ROOT_USER", MINIO_USER)
            .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASSWORD)
            .withEnv("MINIO_API_PORT_NUMBER", "9000")
            .withEnv("MINIO_CONSOLE_PORT_NUMBER", "9001")
            .withCommand("/opt/bitnami/scripts/minio/run.sh")
            .withExposedPorts(9000)
            // Bitnami setup starts a temporary server on the same port and stops it before run.sh.
            // Its 200 response cannot establish readiness for the subsequent import requests.
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*\\*\\* Starting MinIO \\*\\*.*\\n", 1))
                    .withStrategy(Wait.forHttp("/minio/health/ready").forPort(9000))
                    .withStartupTimeout(Duration.ofSeconds(90)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT);
        registry.add("app.seed.community-id", () -> COMMUNITY);
        registry.add("app.object-storage.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("app.object-storage.access-key", () -> MINIO_USER);
        registry.add("app.object-storage.secret-key", () -> MINIO_PASSWORD);
        registry.add("app.object-storage.bucket", () -> "knowledge-import-test");
        registry.add("app.knowledge.document-import.temp-dir", () ->
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "pa-21b-it-" + UUID.randomUUID()).toString());
        registry.add("app.knowledge.document-import.maintenance-initial-delay-ms", () -> "3600000");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private DocumentImportKeyCodec keyCodec;
    @Autowired private DocumentImportMaintenanceService maintenance;
    @Autowired private DocumentImportObjectStorage objects;
    @Autowired private DocumentImportActivityRegistry activity;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private String adminUser;
    private Auth admin;
    private String repairUser;
    private Auth repair;

    @BeforeEach
    void seedUsersAndCleanImportRows() throws Exception {
        // P018 V49：先按 FK 依赖清修订版/章节/受众，再解除 published_version_id 引用。
        seed.update("DELETE FROM knowledge_citation");
        seed.update("DELETE FROM knowledge_section");
        seed.update("DELETE FROM knowledge_article_audience");
        seed.update("DELETE FROM knowledge_article_source_link");
        seed.update("DELETE FROM knowledge_source_document");
        seed.update("DELETE FROM knowledge_article_source");
        seed.update("DELETE FROM knowledge_import_credential");
        seed.update("DELETE FROM knowledge_article_event");
        seed.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        seed.update("DELETE FROM knowledge_article_version");
        seed.update("DELETE FROM knowledge_article");
        seed.update("DELETE FROM spring_session_attributes");
        seed.update("DELETE FROM spring_session");
        adminUser = "import-admin-" + UUID.randomUUID().toString().substring(0, 8);
        repairUser = "import-repair-" + UUID.randomUUID().toString().substring(0, 8);
        seedAccount(adminUser, "Admin@2026", "ROLE-001");
        seedAccount(repairUser, "Repair@2026", "ROLE-004");
        admin = login(adminUser, "Admin@2026");
        repair = login(repairUser, "Repair@2026");
    }

    @Test
    void pdfCreatesDraftSourceAuditObjectAndSuccessfulReplay(CapturedOutput output) throws Exception {
        byte[] pdf = pdf("SAFE_IMPORT_BODY_SENTINEL");
        MvcResult first = upload(admin, "same-key", "安全导入标题", "original-secret-name.pdf", pdf)
                .andExpect(status().isCreated()).andReturn();
        JsonNode response = body(first);
        assertEquals("DRAFT", response.get("status").asText());
        assertEquals("pdf", response.get("sourceFormat").asText());
        assertFalse(response.toString().contains("original-secret-name.pdf"));
        assertFalse(response.toString().contains("SAFE_IMPORT_BODY_SENTINEL"));
        assertEquals("false", first.getResponse().getHeader("Idempotency-Replayed"));

        UUID articleId = UUID.fromString(response.get("articleId").asText());
        var sources = seed.queryForList("SELECT d.import_claim_token, d.object_key, d.file_sha256, "
                        + "d.file_size_bytes, d.extracted_text FROM knowledge_source_document d "
                        + "JOIN knowledge_article_source_link l ON l.tenant_id = d.tenant_id "
                        + "AND l.community_id = d.community_id AND l.source_document_id = d.id "
                        + "WHERE l.article_id = ?", articleId);
        assertEquals(1, sources.size());
        assertNotNull(sources.get(0).get("import_claim_token"));
        assertEquals((long) pdf.length, ((Number) sources.get(0).get("file_size_bytes")).longValue());
        assertTrue(((String) sources.get(0).get("extracted_text")).contains("SAFE_IMPORT_BODY_SENTINEL"));
        String objectKey = (String) sources.get(0).get("object_key");
        MinioClient client = minio();
        client.statObject(StatObjectArgs.builder().bucket("knowledge-import-test").object(objectKey).build());
        // V30 旧表冻结：新导入只写 knowledge_source_document + 1:N 链接。
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article_source", Integer.class));

        String audit = seed.queryForObject("SELECT context::text FROM audit_event WHERE object_id = ? "
                + "AND action = 'KNOWLEDGE_DOCUMENT_IMPORTED'", String.class, articleId);
        assertFalse(audit.contains("SAFE_IMPORT_BODY_SENTINEL"));
        assertFalse(audit.contains("original-secret-name.pdf"));
        assertFalse(output.toString().contains("SAFE_IMPORT_BODY_SENTINEL"));
        assertFalse(output.toString().contains("original-secret-name.pdf"));

        MvcResult replay = upload(admin, "same-key", "安全导入标题", "renamed.pdf", pdf)
                .andExpect(status().isCreated()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(articleId.toString(), body(replay).get("articleId").asText());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_article WHERE id = ?", Integer.class,
                articleId));

        upload(admin, "same-key", "另一个标题", "original-secret-name.pdf", pdf).andExpect(status().isConflict());
    }

    @Test
    void docxIsAcceptedAndInvalidFileCreatesNoDraft() throws Exception {
        MvcResult result = upload(admin, "docx-key", "DOCX 导入", "policy.docx", docx("DOCX_SAFE_TEXT"))
                .andExpect(status().isCreated()).andReturn();
        assertEquals("docx", body(result).get("sourceFormat").asText());

        int before = seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class);
        upload(admin, "bad-key", "损坏文件", "broken.pdf", "not-a-pdf".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isBadRequest());
        assertEquals(before, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
    }

    @Test
    void encryptedEmptyAndOversizedDocumentsCreateNoDraft() throws Exception {
        int before = seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class);
        upload(admin, "empty-pdf", "空 PDF", "empty.pdf", emptyPdf())
                .andExpect(status().isBadRequest());
        upload(admin, "encrypted-pdf", "加密 PDF", "encrypted.pdf", encryptedPdf())
                .andExpect(status().isBadRequest());
        upload(admin, "oversized-pdf", "超限 PDF", "large.pdf", new byte[10 * 1024 * 1024 + 1])
                .andExpect(status().isBadRequest());
        assertEquals(before, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
    }

    @Test
    void roleGateAndDatabaseClaimAllowOnlyOneConcurrentRequest() throws Exception {
        upload(repair, "repair-key", "无权导入", "valid.pdf", pdf("NO"))
                .andExpect(status().isForbidden());

        byte[] payload = pdf("CONCURRENT_IMPORT_TEXT");
        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> uploadStatus(admin, "race-key", payload));
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> uploadStatus(admin, "race-key", payload));
        int firstStatus = first.get(30, TimeUnit.SECONDS);
        int secondStatus = second.get(30, TimeUnit.SECONDS);
        assertTrue((firstStatus == 201 && secondStatus == 409) || (firstStatus == 409 && secondStatus == 201),
                "唯一约束下同键并发只能有一个成功 claim");
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
    }

    @Test
    void sourceRlsRequiresBothTenantAndCommunity() throws Exception {
        MvcResult created = upload(admin, "rls-key", "RLS 文档", "rls.pdf", pdf("RLS_TEXT"))
                .andExpect(status().isCreated()).andReturn();
        UUID articleId = UUID.fromString(body(created).get("articleId").asText());
        try (Connection connection = DriverManagerDataSourceBuilder.applicationConnection(POSTGRES.getJdbcUrl());
             PreparedStatement setTenant = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)");
             PreparedStatement setCommunity = connection.prepareStatement("SELECT set_config('app.community_id', ?, true)");
             PreparedStatement query = connection.prepareStatement("SELECT count(*) FROM knowledge_article_source_link "
                     + "WHERE article_id = ?")) {
            connection.setAutoCommit(false);
            setTenant.setString(1, TENANT); setTenant.execute();
            setCommunity.setString(1, "33333333-3333-3333-3333-333333333333"); setCommunity.execute();
            query.setObject(1, articleId);
            try (var rows = query.executeQuery()) { rows.next(); assertEquals(0, rows.getInt(1)); }
            setTenant.setString(1, "44444444-4444-4444-4444-444444444444"); setTenant.execute();
            setCommunity.setString(1, COMMUNITY); setCommunity.execute();
            try (var rows = query.executeQuery()) { rows.next(); assertEquals(0, rows.getInt(1)); }
            setTenant.setString(1, TENANT); setTenant.execute();
            try (var rows = query.executeQuery()) { rows.next(); assertEquals(1, rows.getInt(1)); }
            connection.rollback();
        }
    }

    @Test
    void expiredCredentialReclaimUsesANewObjectKey() throws Exception {
        byte[] content = pdf("NEW_GENERATION_TEXT");
        MvcResult first = upload(admin, "expiry-key", "到期重领", "first.pdf", content)
                .andExpect(status().isCreated()).andReturn();
        UUID firstArticle = UUID.fromString(body(first).get("articleId").asText());
        String firstObject = seed.queryForObject("SELECT d.object_key FROM knowledge_source_document d "
                + "JOIN knowledge_article_source_link l ON l.tenant_id = d.tenant_id "
                + "AND l.community_id = d.community_id AND l.source_document_id = d.id "
                + "WHERE l.article_id = ?", String.class, firstArticle);
        String physicalKey = physicalKey(adminUser, "expiry-key");
        seed.update("UPDATE knowledge_import_credential SET expires_at = clock_timestamp() - INTERVAL '1 second' "
                + "WHERE tenant_id = ? AND idem_key = ?", UUID.fromString(TENANT), physicalKey);

        MvcResult reclaimed = upload(admin, "expiry-key", "到期重领", "second.pdf", content)
                .andExpect(status().isCreated()).andReturn();
        assertEquals("false", reclaimed.getResponse().getHeader("Idempotency-Replayed"));
        UUID secondArticle = UUID.fromString(body(reclaimed).get("articleId").asText());
        String secondObject = seed.queryForObject("SELECT d.object_key FROM knowledge_source_document d "
                + "JOIN knowledge_article_source_link l ON l.tenant_id = d.tenant_id "
                + "AND l.community_id = d.community_id AND l.source_document_id = d.id "
                + "WHERE l.article_id = ?", String.class, secondArticle);
        assertFalse(firstObject.equals(secondObject));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
    }

    @Test
    void successfulReplayRechecksVisibleSourceBeforeReturningArticle() throws Exception {
        byte[] content = pdf("SOURCE_VISIBILITY_TEXT");
        MvcResult created = upload(admin, "source-visibility-key", "来源可见性", "source.pdf", content)
                .andExpect(status().isCreated()).andReturn();
        UUID articleId = UUID.fromString(body(created).get("articleId").asText());
        UUID sourceDocumentId = seed.queryForObject("SELECT source_document_id "
                + "FROM knowledge_article_source_link WHERE article_id = ?", UUID.class, articleId);
        seed.update("DELETE FROM knowledge_article_source_link WHERE article_id = ?", articleId);
        seed.update("DELETE FROM knowledge_source_document WHERE id = ?", sourceDocumentId);

        MvcResult replay = upload(admin, "source-visibility-key", "来源可见性", "renamed.pdf", content)
                .andExpect(status().isNotFound()).andReturn();

        assertTrue(body(replay).toString().contains("NOT_FOUND"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_article WHERE id = ?",
                Integer.class, articleId));
    }

    @Test
    void sourceFailureRollsBackArticleAuditAndCredentialCompletionWithoutDeletingObject() throws Exception {
        int articlesBefore = seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class);
        int sourcesBefore = seed.queryForObject("SELECT count(*) FROM knowledge_source_document", Integer.class);
        int linksBefore = seed.queryForObject("SELECT count(*) FROM knowledge_article_source_link", Integer.class);
        int auditsBefore = seed.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action = 'KNOWLEDGE_DOCUMENT_IMPORTED'", Integer.class);
        seed.execute("CREATE OR REPLACE FUNCTION test_fail_import_source() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected source failure'; END $$");
        seed.execute("CREATE TRIGGER test_fail_import_source BEFORE INSERT ON knowledge_source_document "
                + "FOR EACH ROW EXECUTE FUNCTION test_fail_import_source()");
        byte[] content = pdf("ROLLBACK_SENTINEL");
        String physicalKey = physicalKey(adminUser, "rollback-key");
        try {
            MvcResult failed = upload(admin, "rollback-key", "事务回滚", "private-name.pdf", content)
                    .andExpect(status().isConflict()).andReturn();
            assertTrue(failed.getResponse().getContentAsString().contains("IMPORT_RECOVERING"));
        } finally {
            seed.execute("DROP TRIGGER IF EXISTS test_fail_import_source ON knowledge_source_document");
            seed.execute("DROP FUNCTION IF EXISTS test_fail_import_source()");
        }
        assertEquals(articlesBefore, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
        assertEquals(sourcesBefore, seed.queryForObject("SELECT count(*) FROM knowledge_source_document", Integer.class));
        assertEquals(linksBefore, seed.queryForObject("SELECT count(*) FROM knowledge_article_source_link", Integer.class));
        assertEquals(auditsBefore, seed.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action = 'KNOWLEDGE_DOCUMENT_IMPORTED'", Integer.class));
        var credential = seed.queryForMap("SELECT status, object_pending, object_key FROM knowledge_import_credential "
                + "WHERE tenant_id = ? AND idem_key = ?", UUID.fromString(TENANT), physicalKey);
        assertEquals("FAILED", credential.get("status"));
        assertEquals(true, credential.get("object_pending"));
        assertTrue(objectExists((String) credential.get("object_key")));
    }

    @Test
    void reconciliationAfterPutCrashDeletesObjectAndReplaysInterruptedSnapshot() throws Exception {
        byte[] content = pdf("CRASH_AFTER_PUT_TEXT");
        String rawKey = "crash-after-put";
        String title = "崩溃恢复";
        String objectKey = "knowledge-import/" + TENANT + "/" + COMMUNITY + "/" + UUID.randomUUID();
        String hash = fingerprint(content, "pdf", title);
        String physicalKey = physicalKey(adminUser, rawKey);
        seedCredential(adminUser, physicalKey, hash, objectKey, "PROCESSING", true);
        putTestObject(objectKey, content);

        upload(admin, rawKey, title, "different.pdf", pdf("DIFFERENT_PAYLOAD"))
                .andExpect(status().isConflict());

        runMaintenance();

        var credential = seed.queryForMap("SELECT status, object_pending, response::text AS response "
                + "FROM knowledge_import_credential WHERE tenant_id = ? AND idem_key = ?",
                UUID.fromString(TENANT), physicalKey);
        assertEquals("FAILED", credential.get("status"));
        assertEquals(true, credential.get("object_pending"));
        assertTrue(((String) credential.get("response")).contains("IMPORT_INTERRUPTED"));
        assertTrue(objectExists(objectKey));
        seed.update("UPDATE knowledge_import_credential SET updated_at = clock_timestamp() - INTERVAL '61 seconds' "
                + "WHERE tenant_id = ? AND idem_key = ?", UUID.fromString(TENANT), physicalKey);
        runMaintenance();
        assertEquals(false, seed.queryForObject("SELECT object_pending FROM knowledge_import_credential "
                + "WHERE tenant_id = ? AND idem_key = ?", Boolean.class, UUID.fromString(TENANT), physicalKey));
        assertObjectMissing(objectKey);
        MvcResult replay = upload(admin, rawKey, title, "retry.pdf", content)
                .andExpect(status().isInternalServerError()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertTrue(body(replay).toString().contains("IMPORT_INTERRUPTED"));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
    }

    @Test
    void compensationKeepsEvidenceWhileOldPutIsActiveAndDeletesLateObjectAfterward() throws Exception {
        byte[] content = pdf("LATE_PUT_TEXT");
        String physicalKey = physicalKey(adminUser, "late-put");
        String objectKey = "knowledge-import/" + TENANT + "/" + COMMUNITY + "/" + UUID.randomUUID();
        seedCredential(adminUser, physicalKey, fingerprint(content, "pdf", "晚到 PUT"), objectKey,
                "FAILED", true);
        assertTrue(activity.start(physicalKey));
        try {
            runMaintenance();
            assertEquals(true, seed.queryForObject("SELECT object_pending FROM knowledge_import_credential "
                    + "WHERE tenant_id = ? AND idem_key = ?", Boolean.class, UUID.fromString(TENANT), physicalKey));
            putTestObject(objectKey, content);
        } finally {
            activity.finish(physicalKey);
        }

        runMaintenance();

        assertObjectMissing(objectKey);
        assertEquals(false, seed.queryForObject("SELECT object_pending FROM knowledge_import_credential "
                + "WHERE tenant_id = ? AND idem_key = ?", Boolean.class, UUID.fromString(TENANT), physicalKey));
    }

    @Test
    void twentyFourHourCredentialCleanupIsIndependentFromNinetyDayOriginalRetention() throws Exception {
        byte[] content = pdf("RETENTION_TEXT");
        MvcResult created = upload(admin, "retention-key", "保留期限", "retention.pdf", content)
                .andExpect(status().isCreated()).andReturn();
        UUID articleId = UUID.fromString(body(created).get("articleId").asText());
        String physicalKey = physicalKey(adminUser, "retention-key");
        var source = seed.queryForMap("SELECT d.id, d.object_key, d.extracted_text "
                + "FROM knowledge_source_document d JOIN knowledge_article_source_link l "
                + "ON l.tenant_id = d.tenant_id AND l.community_id = d.community_id "
                + "AND l.source_document_id = d.id WHERE l.article_id = ?", articleId);
        UUID sourceId = (UUID) source.get("id");
        String objectKey = (String) source.get("object_key");
        assertNotNull(source.get("extracted_text"));

        seed.update("UPDATE knowledge_import_credential SET expires_at = clock_timestamp() - INTERVAL '1 second' "
                + "WHERE tenant_id = ? AND idem_key = ?", UUID.fromString(TENANT), physicalKey);
        runMaintenance();
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_import_credential "
                + "WHERE tenant_id = ? AND idem_key = ?", Integer.class, UUID.fromString(TENANT), physicalKey));
        assertEquals("PENDING", seed.queryForObject("SELECT cleanup_status FROM knowledge_source_document "
                + "WHERE id = ?", String.class, sourceId));
        assertTrue(objectExists(objectKey));

        seed.update("UPDATE knowledge_source_document SET original_expires_at = clock_timestamp() - INTERVAL '1 second' "
                + "WHERE id = ?", sourceId);
        runMaintenance();
        assertEquals("DELETED", seed.queryForObject("SELECT cleanup_status FROM knowledge_source_document "
                + "WHERE id = ?", String.class, sourceId));
        assertNull(seed.queryForObject("SELECT extracted_text FROM knowledge_source_document "
                + "WHERE id = ?", String.class, sourceId));
        assertObjectMissing(objectKey);
    }

    private org.springframework.test.web.servlet.ResultActions upload(Auth auth, String key, String title,
                                                                       String filename, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/v1/knowledge/documents/import")
                .file(new MockMultipartFile("file", filename, "application/octet-stream", content))
                .param("title", title)
                .header("Idempotency-Key", key)
                .with(withXsrf(auth)));
    }

    private int uploadStatus(Auth auth, String key, byte[] content) {
        try {
            return upload(auth, key, "并发标题", "concurrent.pdf", content).andReturn().getResponse().getStatus();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private byte[] pdf(String text) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(40, 700);
                stream.showText(text);
                stream.endText();
            }
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    private byte[] emptyPdf() throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    private byte[] encryptedPdf() throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "user-secret",
                    new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            document.save(bytes);
            return bytes.toByteArray();
        }
    }

    private byte[] docx(String text) throws Exception {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText(text);
            document.write(bytes);
            return bytes.toByteArray();
        }
    }

    private void seedAccount(String username, String password, String role) {
        UUID accountId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, "
                        + "password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                accountId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), username, "文档导入测试",
                passwordEncoder.encode(password));
        seed.update("INSERT INTO role_assignment (id, account_id, tenant_id, role) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), accountId, UUID.fromString(TENANT), role);
    }

    private Auth login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/internal/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        Cookie session = result.getResponse().getCookie("SESSION");
        assertNotNull(xsrf); assertNotNull(session);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private MinioClient minio() {
        return MinioClient.builder().endpoint("http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000))
                .credentials(MINIO_USER, MINIO_PASSWORD).build();
    }

    private UUID actorId(String username) {
        return seed.queryForObject("SELECT id FROM internal_account WHERE username = ?", UUID.class, username);
    }

    private String physicalKey(String username, String rawKey) {
        return keyCodec.physicalKey(UUID.fromString(TENANT), UUID.fromString(COMMUNITY), actorId(username),
                DocumentImportKeyCodec.OPERATION_ID, rawKey);
    }

    private String fingerprint(byte[] content, String format, String title) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        return keyCodec.requestFingerprint(digest, format, content.length, title, null);
    }

    private void seedCredential(String username, String physicalKey, String requestHash, String objectKey,
                                String status, boolean objectPending) {
        UUID claimToken = UUID.randomUUID();
        seed.update("INSERT INTO knowledge_import_credential (tenant_id, idem_key, community_id, actor_id, "
                        + "request_hash, status, object_key, object_pending, claim_token, claim_expires_at, "
                        + "pending_since, response, expires_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp() - INTERVAL '2 minutes', "
                        + "CASE WHEN ? THEN clock_timestamp() - INTERVAL '121 seconds' ELSE NULL END, "
                        + "CASE WHEN ? = 'FAILED' THEN '{\"code\":\"IMPORT_STORAGE_FAILED\",\"status\":500,"
                        + "\"detail\":\"安全保存失败\"}'::jsonb ELSE NULL END, "
                        + "clock_timestamp() + INTERVAL '24 hours', clock_timestamp() - INTERVAL '2 minutes', "
                        + "clock_timestamp() - INTERVAL '2 minutes')",
                UUID.fromString(TENANT), physicalKey, UUID.fromString(COMMUNITY), actorId(username), requestHash,
                status, objectKey, objectPending, claimToken, objectPending, status);
    }

    private void putTestObject(String objectKey, byte[] content) throws Exception {
        Path file = Files.createTempFile("pa-21b-object-", ".bin");
        try {
            Files.write(file, content);
            objects.put(file, content.length, "pdf", objectKey);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private boolean objectExists(String objectKey) throws Exception {
        try {
            minio().statObject(StatObjectArgs.builder().bucket("knowledge-import-test").object(objectKey).build());
            return true;
        } catch (ErrorResponseException missing) {
            if ("NoSuchKey".equals(missing.errorResponse().code())) return false;
            throw missing;
        }
    }

    private void assertObjectMissing(String objectKey) throws Exception {
        ErrorResponseException missing = org.junit.jupiter.api.Assertions.assertThrows(ErrorResponseException.class,
                () -> minio().statObject(StatObjectArgs.builder().bucket("knowledge-import-test")
                        .object(objectKey).build()));
        assertEquals("NoSuchKey", missing.errorResponse().code());
    }

    private void runMaintenance() {
        TenantContext scope = new TenantContext(UUID.fromString(TENANT), UUID.fromString(COMMUNITY), null);
        try (TenantContext.Scope ignored = TenantContext.bind(scope)) {
            maintenance.maintain(scope);
        }
    }

    private record Auth(String session, String xsrf) { }

    private static final class DriverManagerDataSourceBuilder {
        static Connection applicationConnection(String jdbcUrl) throws Exception {
            return java.sql.DriverManager.getConnection(jdbcUrl, "application_role", "app_placeholder_2026");
        }
    }
}
