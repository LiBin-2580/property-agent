package com.propertyagent.server.knowledge;

import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import jakarta.servlet.http.Cookie;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import com.propertyagent.server.knowledge.application.DocumentImportMaintenanceService;
import com.propertyagent.server.shared.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P018 待编译来源上传：仅写 knowledge_source_document、幂等重放与 90 天清理。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class KnowledgeCurationSourceIntegrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";
    private static final String MINIO_USER = "minioadmin";
    private static final String MINIO_PASSWORD = "minioadmin";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse("bitnamilegacy/minio:2024.12.18-debian-12-r0@sha256:cce234b4381a169d80836584d966bb5c82365e5f7f0becfcf2d1cf8c57be754b"))
            .withEnv("MINIO_ROOT_USER", MINIO_USER)
            .withEnv("MINIO_ROOT_PASSWORD", MINIO_PASSWORD)
            .withEnv("MINIO_API_PORT_NUMBER", "9000")
            .withEnv("MINIO_CONSOLE_PORT_NUMBER", "9001")
            .withCommand("/opt/bitnami/scripts/minio/run.sh")
            .withExposedPorts(9000)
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
                java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "pa-p018-t04-" + UUID.randomUUID()).toString());
        registry.add("app.knowledge.document-import.maintenance-initial-delay-ms", () -> "3600000");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private DocumentImportMaintenanceService maintenance;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private Auth admin;
    private Auth customerService;

    @BeforeEach
    void seedUsersAndCleanSourceRows() throws Exception {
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
        String adminUser = "curation-admin-" + UUID.randomUUID().toString().substring(0, 8);
        String csUser = "curation-cs-" + UUID.randomUUID().toString().substring(0, 8);
        seedAccount(adminUser, "Admin@2026", "ROLE-001");
        seedAccount(csUser, "Cs@2026", "ROLE-002");
        admin = login(adminUser, "Admin@2026");
        customerService = login(csUser, "Cs@2026");
    }

    @Test
    void uploadCreatesOnlySourceDocumentAndReplaysIdempotently() throws Exception {
        byte[] pdf = pdf("CURATION_SOURCE_BODY");
        MvcResult first = upload(admin, "curation-key", "policy.pdf", pdf)
                .andExpect(status().isCreated()).andReturn();
        JsonNode response = body(first);
        UUID sourceDocumentId = UUID.fromString(response.get("sourceDocumentId").asText());
        assertEquals("pdf", response.get("sourceFormat").asText());
        String extractedText = seed.queryForObject("SELECT extracted_text FROM knowledge_source_document "
                + "WHERE id = ?", String.class, sourceDocumentId);
        assertNotNull(extractedText);
        assertEquals(extractedText.codePointCount(0, extractedText.length()),
                response.get("charCount").asInt());
        assertTrue(extractedText.contains("CURATION_SOURCE_BODY"));
        assertNotNull(response.get("createdAt").asText());
        assertFalse(response.toString().contains("CURATION_SOURCE_BODY"));
        assertEquals("false", first.getResponse().getHeader("Idempotency-Replayed"));

        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article_source_link", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article_source", Integer.class));
        var source = seed.queryForMap("SELECT extracted_text, object_key, cleanup_status "
                + "FROM knowledge_source_document WHERE id = ?", sourceDocumentId);
        assertEquals("CURATION_SOURCE_BODY",
                ((String) source.get("extracted_text")).trim());
        assertEquals("PENDING", source.get("cleanup_status"));
        assertNotNull(source.get("object_key"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM audit_event WHERE action = "
                + "'KNOWLEDGE_CURATION_SOURCE_UPLOADED' AND object_id = ?", Integer.class, sourceDocumentId));

        MvcResult replay = upload(admin, "curation-key", "renamed.pdf", pdf)
                .andExpect(status().isCreated()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(sourceDocumentId.toString(), body(replay).get("sourceDocumentId").asText());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_source_document", Integer.class));

        upload(admin, "curation-key", "different.pdf", pdf("DIFFERENT_BODY"))
                .andExpect(status().isConflict());
    }

    @Test
    void uploadRequiresManagerRole() throws Exception {
        byte[] pdf = pdf("ROLE_GATE");
        upload(customerService, "cs-key", "policy.pdf", pdf).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/v1/knowledge/curation-sources")
                        .file(new MockMultipartFile("file", "policy.pdf", "application/octet-stream", pdf))
                        .header("Idempotency-Key", "anon-key")
                        .cookie(new Cookie("XSRF-TOKEN", "anonymous-csrf"))
                        .header("X-XSRF-TOKEN", "anonymous-csrf"))
                .andExpect(status().isUnauthorized());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_source_document", Integer.class));
    }

    @Test
    void invalidFileCreatesNoSourceDocument() throws Exception {
        upload(admin, "invalid-key", "broken.pdf", "not-a-pdf".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isBadRequest());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_source_document", Integer.class));
    }

    @Test
    void ninetyDayCleanupDeletesObjectAndClearsExtractedText() throws Exception {
        MvcResult created = upload(admin, "cleanup-key", "policy.pdf", pdf("CLEANUP_TEXT"))
                .andExpect(status().isCreated()).andReturn();
        UUID sourceDocumentId = UUID.fromString(body(created).get("sourceDocumentId").asText());
        var source = seed.queryForMap("SELECT object_key FROM knowledge_source_document WHERE id = ?",
                sourceDocumentId);
        String objectKey = (String) source.get("object_key");
        assertTrue(objectExists(objectKey));

        seed.update("UPDATE knowledge_source_document SET original_expires_at = clock_timestamp() "
                + "- INTERVAL '1 second' WHERE id = ?", sourceDocumentId);
        runMaintenance();

        assertEquals("DELETED", seed.queryForObject("SELECT cleanup_status FROM knowledge_source_document "
                + "WHERE id = ?", String.class, sourceDocumentId));
        assertNull(seed.queryForObject("SELECT extracted_text FROM knowledge_source_document "
                + "WHERE id = ?", String.class, sourceDocumentId));
        assertObjectMissing(objectKey);
    }

    @Test
    void curationSourceRowsRespectDoubleDomainRls() throws Exception {
        MvcResult created = upload(admin, "rls-key", "policy.pdf", pdf("RLS_CURATION_TEXT"))
                .andExpect(status().isCreated()).andReturn();
        UUID sourceDocumentId = UUID.fromString(body(created).get("sourceDocumentId").asText());
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                "application_role", "app_placeholder_2026")) {
            connection.setAutoCommit(false);
            try (var setTenant = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)");
                 var setCommunity = connection.prepareStatement("SELECT set_config('app.community_id', ?, true)");
                 var query = connection.prepareStatement("SELECT count(*) FROM knowledge_source_document WHERE id = ?")) {
                setTenant.setString(1, TENANT);
                setTenant.execute();
                setCommunity.setString(1, "33333333-3333-3333-3333-333333333333");
                setCommunity.execute();
                query.setObject(1, sourceDocumentId);
                try (var rows = query.executeQuery()) {
                    rows.next();
                    assertEquals(0, rows.getInt(1));
                }
                setCommunity.setString(1, COMMUNITY);
                setCommunity.execute();
                try (var rows = query.executeQuery()) {
                    rows.next();
                    assertEquals(1, rows.getInt(1));
                }
            }
            connection.rollback();
        }
    }

    private org.springframework.test.web.servlet.ResultActions upload(
            Auth auth, String key, String filename, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/v1/knowledge/curation-sources")
                .file(new MockMultipartFile("file", filename, "application/octet-stream", content))
                .header("Idempotency-Key", key)
                .with(withXsrf(auth)));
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

    private void seedAccount(String username, String password, String role) {
        UUID accountId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, "
                        + "password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                accountId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), username, "来源上传测试",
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
        assertNotNull(xsrf);
        assertNotNull(session);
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

    private boolean objectExists(String objectKey) throws Exception {
        try {
            minio().statObject(StatObjectArgs.builder().bucket("knowledge-import-test").object(objectKey).build());
            return true;
        } catch (ErrorResponseException missing) {
            if ("NoSuchKey".equals(missing.errorResponse().code())) {
                return false;
            }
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
}
