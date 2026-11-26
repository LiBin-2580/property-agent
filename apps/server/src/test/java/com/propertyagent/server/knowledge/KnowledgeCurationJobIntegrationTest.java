package com.propertyagent.server.knowledge;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import com.propertyagent.server.knowledge.application.KnowledgeCurationRuntimeClient;
import com.propertyagent.server.knowledge.application.KnowledgeCurationWorker;
import com.propertyagent.server.shared.TenantContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P018 Ticket 05：策展作业受理、Worker 原子落库与逐页审核门禁。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeCurationJobIntegrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";
    private static final String JOB_PATH = "/api/v1/knowledge/curation-jobs";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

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
        registry.add("app.knowledge.curation.daily-limit", () -> "3");
        registry.add("app.knowledge.curation.worker-initial-delay-ms", () -> "3600000");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private KnowledgeCurationWorker worker;
    @MockitoBean private KnowledgeCurationRuntimeClient runtime;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private Auth admin;
    private Auth customerService;
    private UUID adminId;

    @BeforeEach
    void seedUsersAndCleanKnowledge() throws Exception {
        reset(runtime);
        seed.update("DELETE FROM knowledge_link");
        seed.update("DELETE FROM knowledge_citation");
        seed.update("DELETE FROM knowledge_section");
        seed.update("DELETE FROM knowledge_article_audience");
        seed.update("DELETE FROM knowledge_article_source_link");
        seed.update("DELETE FROM knowledge_source_document");
        seed.update("DELETE FROM knowledge_article_source");
        seed.update("DELETE FROM knowledge_article_event");
        seed.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        seed.update("DELETE FROM knowledge_article_version");
        seed.update("DELETE FROM knowledge_article");
        seed.update("DELETE FROM knowledge_curation_job");
        seed.update("DELETE FROM spring_session_attributes");
        seed.update("DELETE FROM spring_session");
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = TRUE, "
                        + "internal_wiki_outbound_enabled = FALSE, version = 0 "
                        + "WHERE tenant_id = ? AND community_id = ?",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));
        String adminUser = "curation-admin-" + UUID.randomUUID().toString().substring(0, 8);
        String csUser = "curation-cs-" + UUID.randomUUID().toString().substring(0, 8);
        adminId = seedAccount(adminUser, "Admin@2026", "ROLE-001");
        seedAccount(csUser, "Cs@2026", "ROLE-002");
        admin = login(adminUser, "Admin@2026");
        customerService = login(csUser, "Cs@2026");
    }

    @Test
    void creationChecksOutboundSwitchRoleAndIdempotency() throws Exception {
        disableCurationOutbound();
        MvcResult blocked = createJob(admin, "outbound-off", compileText("制度原文"))
                .andExpect(status().isForbidden()).andReturn();
        assertEquals("EXTERNAL_SEND_DISABLED", readJson(blocked).path("code").asText());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_curation_job", Integer.class));
        verify(runtime, never()).curateChunk(any());

        enableCurationOutbound();
        createJob(customerService, "cs-role", compileText("制度原文"))
                .andExpect(status().isForbidden());

        JsonNode first = readJson(createJob(admin, "same-key", compileText("消防通道不得堆放杂物。"))
                .andExpect(status().isAccepted()).andReturn());
        mvc.perform(get(JOB_PATH + "/" + first.get("jobId").asText()).with(xsrf(customerService)))
                .andExpect(status().isForbidden());
        mvc.perform(get(JOB_PATH + "/" + UUID.randomUUID()).with(xsrf(admin)))
                .andExpect(status().isNotFound());
        JsonNode replay = readJson(createJob(admin, "same-key", compileText("消防通道不得堆放杂物。"))
                .andExpect(status().isAccepted()).andReturn());
        assertEquals(first.get("jobId").asText(), replay.get("jobId").asText());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_curation_job", Integer.class));

        createJob(admin, "same-key", compileText("不同载荷"))
                .andExpect(status().isConflict());
    }

    @Test
    void dailyQuotaReturns429() throws Exception {
        createJob(admin, "quota-1", compileText("制度一")).andExpect(status().isAccepted());
        createJob(admin, "quota-2", compileText("制度二")).andExpect(status().isAccepted());
        createJob(admin, "quota-3", compileText("制度三")).andExpect(status().isAccepted());
        createJob(admin, "quota-4", compileText("制度四")).andExpect(status().isTooManyRequests());
    }

    @Test
    void workerPersistsInReviewRevisionsCitationsAndProposedLinks() throws Exception {
        when(runtime.curateChunk(any())).thenAnswer(invocation -> {
            java.sql.Timestamp lease = seed.queryForObject(
                    "SELECT claim_expires_at FROM knowledge_curation_job WHERE status = 'RUNNING'",
                    java.sql.Timestamp.class);
            assertTrue(lease.toInstant().isAfter(java.time.Instant.now().plusSeconds(80)),
                    "每次分块前必须续约 90 秒租约");
            return chunk(
                    proposal("CREATE_PAGE", null, "fire-safety", "消防通道管理",
                            "# 消防通道\n\n消防通道不得堆放杂物。", "STAFF",
                            "消防通道不得堆放杂物", "第一条", "evacuation"),
                    proposal("CREATE_PAGE", null, "evacuation", "疏散通道管理",
                            "# 疏散通道\n\n疏散通道保持畅通。", "OWNER",
                            "疏散通道保持畅通", "第二条", null));
        });
        String rawText = "消防通道不得堆放杂物。疏散通道保持畅通。";
        JsonNode job = readJson(createJob(admin, "success-key", compileText(rawText))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());

        assertTrue(worker.processOne(scope()));

        assertEquals("SUCCEEDED", seed.queryForObject("SELECT status FROM knowledge_curation_job "
                + "WHERE id = ?", String.class, jobId));
        assertEquals("deepseek-flash", seed.queryForObject("SELECT model_id FROM knowledge_curation_job "
                + "WHERE id = ?", String.class, jobId));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM knowledge_article WHERE status = 'DRAFT'",
                Integer.class));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM knowledge_article_version "
                + "WHERE status = 'IN_REVIEW' AND source_kind = 'LLM_DRAFT'", Integer.class));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM knowledge_article_audience "
                + "WHERE audience = 'STAFF' AND allowed_roles IS NULL", Integer.class));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM knowledge_citation WHERE verified = TRUE",
                Integer.class));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_link WHERE status = 'PROPOSED' "
                + "AND relation = 'RELATED'", Integer.class));

        JsonNode response = readJson(mvc.perform(get(JOB_PATH + "/" + jobId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("SUCCEEDED", response.get("status").asText());
        assertEquals(2, response.get("proposals").size());
        assertEquals("IN_REVIEW", response.get("proposals").get(0).get("status").asText());

        UUID articleId = UUID.fromString(response.get("proposals").get(0).get("articleId").asText());
        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/publish").with(xsrf(admin)))
                .andExpect(status().isConflict());
        JsonNode approved = readJson(mvc.perform(post("/api/v1/knowledge/articles/" + articleId
                        + "/working-revision/approve").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PUBLISHED", approved.get("status").asText());
    }

    @Test
    void workingRevisionReadShowsCitationsAndWarningsForManagerOnly() throws Exception {
        when(runtime.curateChunk(any())).thenReturn(chunk(
                proposal("CREATE_PAGE", null, "arrears-notice", "欠费通知口径",
                        "# 欠费通知\n\n联系电话13800138000，当前欠费 320 元。", "STAFF",
                        "未落地的引用条款", null, null)));
        JsonNode job = readJson(createJob(admin, "review-read", compileText("消防通道不得堆放杂物。"))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());
        assertTrue(worker.processOne(scope()));

        JsonNode proposal = readJson(mvc.perform(get(JOB_PATH + "/" + jobId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn()).get("proposals").get(0);
        UUID articleId = UUID.fromString(proposal.get("articleId").asText());
        assertEquals(1, proposal.get("unverifiedCitationCount").asInt());
        assertEquals(2, proposal.get("warningCount").asInt());

        JsonNode revision = readJson(mvc.perform(get("/api/v1/knowledge/articles/" + articleId
                        + "/working-revision").with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("IN_REVIEW", revision.get("status").asText());
        assertEquals("LLM_DRAFT", revision.get("sourceKind").asText());
        assertEquals(1, revision.get("citations").size());
        assertEquals("未落地的引用条款", revision.get("citations").get(0).get("quote").asText());
        assertTrue(!revision.get("citations").get(0).get("verified").asBoolean());
        assertEquals("PHONE_NUMBER", revision.get("piiWarnings").get(0).asText());
        assertEquals("DYNAMIC_BILLING_FACT", revision.get("dynamicFactWarnings").get(0).asText());

        mvc.perform(get("/api/v1/knowledge/articles/" + articleId + "/working-revision")
                        .with(xsrf(customerService)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/knowledge/articles/" + UUID.randomUUID() + "/working-revision")
                        .with(xsrf(admin)))
                .andExpect(status().isNotFound());
    }

    @Test
    void secondChunkFailureLeavesNoDraftOrLink() throws Exception {
        String rawText = "制度条款。".repeat(2_500);
        when(runtime.curateChunk(any()))
                .thenReturn(chunk(proposal("CREATE_PAGE", null, "partial-page", "部分提案",
                        "# 部分提案\n\n制度条款。", "STAFF", "制度条款", "第一条", null)))
                .thenThrow(new KnowledgeCurationRuntimeClient.KnowledgeCurationException(
                        "CURATION_MODEL_UNAVAILABLE"));
        JsonNode job = readJson(createJob(admin, "chunk-fail", compileText(rawText))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());

        assertTrue(worker.processOne(scope()));

        Map<String, Object> failed = seed.queryForMap("SELECT status, error_code "
                + "FROM knowledge_curation_job WHERE id = ?", jobId);
        assertEquals("FAILED", failed.get("status"));
        assertEquals("CURATION_MODEL_UNAVAILABLE", failed.get("error_code"));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article_version", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_section", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_link", Integer.class));
        verify(runtime, org.mockito.Mockito.times(2)).curateChunk(any());
    }

    @Test
    void activeWorkingRevisionIsConflictSkippedWithoutOverwritingDraft() throws Exception {
        UUID articleId = createPublishedArticle("门禁制度", "门禁制度正文");
        mvc.perform(put("/api/v1/knowledge/articles/" + articleId).with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"门禁制度\",\"content\":\"人工草稿正文\"}"))
                .andExpect(status().isOk());
        int versionsBefore = seed.queryForObject("SELECT count(*) FROM knowledge_article_version "
                + "WHERE article_id = ?", Integer.class, articleId);

        when(runtime.curateChunk(any())).thenReturn(chunk(
                proposal("UPDATE_PAGE", articleId.toString(), "access-policy", "门禁制度（AI）",
                        "# 门禁\n\nAI 提案正文。", "STAFF", null, null, null),
                proposal("CREATE_PAGE", null, "access-guide", "门禁指引",
                        "# 门禁指引\n\n新页正文。", "STAFF", null, null, null)));
        JsonNode job = readJson(createJob(admin, "conflict-key", compileText("门禁制度正文。"))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());

        assertTrue(worker.processOne(scope()));

        assertEquals(versionsBefore, seed.queryForObject("SELECT count(*) FROM knowledge_article_version "
                + "WHERE article_id = ?", Integer.class, articleId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_article_version "
                + "WHERE article_id = ? AND status = 'DRAFT'", Integer.class, articleId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_article_version "
                + "WHERE source_kind = 'LLM_DRAFT' AND status = 'IN_REVIEW'", Integer.class));
        JsonNode response = readJson(mvc.perform(get(JOB_PATH + "/" + jobId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, response.get("proposals").size());
        assertEquals("CONFLICT_SKIPPED", response.get("proposals").get(0).get("status").asText());
        assertEquals("ACTIVE_WORKING_REVISION",
                response.get("proposals").get(0).get("conflictReason").asText());
        assertEquals("IN_REVIEW", response.get("proposals").get(1).get("status").asText());
    }

    @Test
    void dispatchRechecksOutboundSwitchWithoutCallingRuntime() throws Exception {
        JsonNode job = readJson(createJob(admin, "dispatch-off", compileText("制度原文"))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());
        disableCurationOutbound();

        assertTrue(worker.processOne(scope()));

        assertEquals("FAILED", seed.queryForObject("SELECT status FROM knowledge_curation_job "
                + "WHERE id = ?", String.class, jobId));
        assertEquals("EXTERNAL_SEND_DISABLED", seed.queryForObject("SELECT error_code "
                + "FROM knowledge_curation_job WHERE id = ?", String.class, jobId));
        verify(runtime, never()).curateChunk(any());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
    }

    @Test
    void outputSectionLimitFailsWholeJobWithoutDrafts() throws Exception {
        StringBuilder content = new StringBuilder("# 大页\n\n");
        for (int index = 0; index < 201; index++) {
            content.append("## 节").append(index).append("\n\n正文。\n\n");
        }
        when(runtime.curateChunk(any())).thenReturn(chunk(
                proposal("CREATE_PAGE", null, "too-many-sections", "超长页面",
                        content.toString(), "STAFF", null, null, null)));
        JsonNode job = readJson(createJob(admin, "section-limit", compileText("制度原文"))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());

        assertTrue(worker.processOne(scope()));

        assertEquals("FAILED", seed.queryForObject("SELECT status FROM knowledge_curation_job "
                + "WHERE id = ?", String.class, jobId));
        assertEquals("CURATION_OUTPUT_LIMIT_EXCEEDED", seed.queryForObject("SELECT error_code "
                + "FROM knowledge_curation_job WHERE id = ?", String.class, jobId));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM knowledge_article_version", Integer.class));
    }

    @Test
    void totalPageLimitTruncatesWithWarning() throws Exception {
        String[] first = new String[11];
        String[] second = new String[11];
        for (int index = 0; index < 11; index++) {
            first[index] = proposal("CREATE_PAGE", null, "first-" + index, "第一批 " + index,
                    "# 第一批\n\n正文。", "STAFF", null, null, null);
            second[index] = proposal("CREATE_PAGE", null, "second-" + index, "第二批 " + index,
                    "# 第二批\n\n正文。", "STAFF", null, null, null);
        }
        when(runtime.curateChunk(any())).thenReturn(chunk(first)).thenReturn(chunk(second));
        JsonNode job = readJson(createJob(admin, "page-limit", compileText("制度条款。".repeat(2_500)))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());

        assertTrue(worker.processOne(scope()));

        assertEquals("SUCCEEDED", seed.queryForObject("SELECT status FROM knowledge_curation_job "
                + "WHERE id = ?", String.class, jobId));
        assertEquals(20, seed.queryForObject("SELECT count(*) FROM knowledge_article", Integer.class));
        String summary = seed.queryForObject("SELECT proposal_summary_json::text "
                + "FROM knowledge_curation_job WHERE id = ?", String.class, jobId);
        assertTrue(summary.contains("OUTPUT_PAGE_LIMIT_TRUNCATED"));
    }

    @Test
    void suggestedOwnerAudienceRequiresExplicitConfirmationAtApproval() throws Exception {
        when(runtime.curateChunk(any())).thenReturn(chunk(
                proposal("CREATE_PAGE", null, "owner-notice", "业主公告",
                        "# 业主公告\n\n公告正文。", "OWNER", null, null, null)));
        JsonNode job = readJson(createJob(admin, "owner-suggestion", compileText("公告正文。"))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());
        assertTrue(worker.processOne(scope()));
        JsonNode response = readJson(mvc.perform(get(JOB_PATH + "/" + jobId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        UUID articleId = UUID.fromString(response.get("proposals").get(0).get("articleId").asText());

        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/working-revision/approve")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/working-revision/approve")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmOwnerExposure\":true}"))
                .andExpect(status().isOk());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_article_audience "
                + "WHERE article_id = ? AND audience = 'OWNER'", Integer.class, articleId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action = 'KNOWLEDGE_OWNER_EXPOSURE_GRANTED' AND object_id = ?",
                Integer.class, articleId));
    }

    @Test
    void expiredLeaseIsMarkedFailed() throws Exception {
        JsonNode job = readJson(createJob(admin, "lease-key", compileText("制度原文"))
                .andExpect(status().isAccepted()).andReturn());
        UUID jobId = UUID.fromString(job.get("jobId").asText());
        seed.update("UPDATE knowledge_curation_job SET status = 'RUNNING', claim_token = ?, "
                + "claim_expires_at = clock_timestamp() - INTERVAL '1 second' WHERE id = ?",
                UUID.randomUUID(), jobId);

        assertEquals(1, worker.expireLeases(scope()));
        assertEquals("FAILED", seed.queryForObject("SELECT status FROM knowledge_curation_job "
                + "WHERE id = ?", String.class, jobId));
        assertEquals("CURATION_LEASE_EXPIRED", seed.queryForObject("SELECT error_code "
                + "FROM knowledge_curation_job WHERE id = ?", String.class, jobId));
    }

    @Test
    void enrichLegacyCreatesTextSourceSnapshot() throws Exception {
        UUID articleId = createPublishedArticle("停车制度", "停车制度正文");
        String body = "{\"jobType\":\"ENRICH_LEGACY\",\"articleIds\":[\"" + articleId + "\"]}";
        createJob(admin, "enrich-key", body).andExpect(status().isAccepted());
        var source = seed.queryForMap("SELECT source_format, extracted_text, cleanup_status "
                + "FROM knowledge_source_document ORDER BY created_at DESC LIMIT 1");
        assertEquals("text", source.get("source_format"));
        assertEquals("NOT_APPLICABLE", source.get("cleanup_status"));
        assertTrue(((String) source.get("extracted_text")).contains("停车制度正文"));
    }

    private UUID createPublishedArticle(String title, String content) throws Exception {
        JsonNode created = readJson(mvc.perform(post("/api/v1/knowledge/articles").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", title, "content", content))))
                .andExpect(status().isCreated()).andReturn());
        UUID articleId = UUID.fromString(created.get("id").asText());
        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/publish").with(xsrf(admin)))
                .andExpect(status().isOk());
        return articleId;
    }

    private ResultActions createJob(Auth auth, String key, String body) throws Exception {
        return mvc.perform(post(JOB_PATH).with(xsrf(auth))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String compileText(String rawText) throws Exception {
        return json.writeValueAsString(Map.of("jobType", "COMPILE_TEXT", "rawText", rawText));
    }

    private KnowledgeCurationRuntimeClient.CurateChunkResponse chunk(String... proposals) throws Exception {
        JsonNode root = json.readTree("{\"schemaVersion\":\"knowledge-wiki-draft-v1\","
                + "\"modelId\":\"deepseek-flash\",\"promptVersion\":\"knowledge-curator-v1\","
                + "\"proposals\":[" + String.join(",", proposals) + "]}");
        return new KnowledgeCurationRuntimeClient.CurateChunkResponse("deepseek-flash",
                "knowledge-curator-v1", root);
    }

    private String proposal(String action, String targetArticleId, String slug, String title,
                            String content, String audience, String quote, String locator,
                            String linkSlug) throws Exception {
        String target = targetArticleId == null ? "null" : "\"" + targetArticleId + "\"";
        String citations = quote == null ? "[]" : "[{\"quote\":"
                + json.writeValueAsString(quote) + ",\"locator\":"
                + (locator == null ? "null" : json.writeValueAsString(locator)) + "}]";
        String links = linkSlug == null ? "[]" : "[{\"targetArticleId\":null,\"targetSlug\":"
                + json.writeValueAsString(linkSlug) + ",\"relation\":\"RELATED\",\"label\":null}]";
        return "{\"action\":\"" + action + "\",\"targetArticleId\":" + target
                + ",\"slug\":\"" + slug + "\",\"title\":" + json.writeValueAsString(title)
                + ",\"summary\":\"摘要\",\"aliases\":[],\"category\":\"制度\",\"pageType\":\"POLICY\","
                + "\"suggestedAudience\":\"" + audience + "\",\"contentMd\":"
                + json.writeValueAsString(content) + ",\"links\":" + links
                + ",\"citations\":" + citations + "}";
    }

    private void enableCurationOutbound() {
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = TRUE "
                + "WHERE tenant_id = ? AND community_id = ?",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));
    }

    private void disableCurationOutbound() {
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = FALSE "
                + "WHERE tenant_id = ? AND community_id = ?",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));
    }

    private String jobErrorCode(String idemKey) {
        return seed.queryForObject("SELECT error_code FROM knowledge_curation_job WHERE idem_key = ?",
                String.class, idemKey);
    }

    private TenantContext scope() {
        return new TenantContext(UUID.fromString(TENANT), UUID.fromString(COMMUNITY), adminId);
    }

    private UUID seedAccount(String username, String password, String role) {
        UUID accountId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, "
                        + "password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                accountId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), username, "策展测试",
                passwordEncoder.encode(password));
        seed.update("INSERT INTO role_assignment (id, account_id, tenant_id, role) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), accountId, UUID.fromString(TENANT), role);
        return accountId;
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

    private RequestPostProcessor xsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        result.getResponse().setCharacterEncoding(StandardCharsets.UTF_8.name());
        return json.readTree(result.getResponse().getContentAsString());
    }

    private record Auth(String session, String xsrf) { }
}
