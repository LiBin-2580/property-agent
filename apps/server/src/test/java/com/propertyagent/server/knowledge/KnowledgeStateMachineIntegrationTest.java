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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P018 双状态机集成测试（STATE-KB-001 完整转移表 / I1～I9 / ADR-025）。
 *
 * <p>对应 TEST-SM-002 / TEST-SM-003（STATE-KB-001 状态机与事件审计）。
 * 覆盖：I5 发布与 I6 停用顺序、{@code DISABLED} 无草稿重发克隆、停用拒绝并发草稿、
 * 未发布页唯一草稿不可丢弃、{@code IN_REVIEW} 微调与未落地引用覆写、I9 受众二次确认与
 * 差量审计。事件、修订版与审计行由容器超级用户直读断言。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeStateMachineIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";
    private static final String ADMIN_USERNAME = "sm-admin";
    private static final String ADMIN_PASSWORD = "SmAdmin@2026";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> SEED_TENANT_ID);
        registry.add("app.seed.community-id", () -> SEED_COMMUNITY_ID);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        jdbc.update("DELETE FROM knowledge_citation");
        jdbc.update("DELETE FROM knowledge_section");
        jdbc.update("DELETE FROM knowledge_article_audience");
        jdbc.update("DELETE FROM knowledge_link");
        jdbc.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        jdbc.update("DELETE FROM knowledge_article_version");
        jdbc.update("DELETE FROM knowledge_article_event");
        jdbc.update("DELETE FROM knowledge_article");
        jdbc.update("DELETE FROM role_assignment");
        jdbc.update("DELETE FROM internal_account");
        jdbc.update("DELETE FROM spring_session_attributes");
        jdbc.update("DELETE FROM spring_session");
        jdbc.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                ADMIN_USERNAME, "状态机管理员", passwordEncoder.encode(ADMIN_PASSWORD));
        jdbc.update("INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')",
                UUID.randomUUID(), ADMIN_USERNAME, UUID.fromString(SEED_TENANT_ID));
    }

    // ---------- I5 / I6 发布与停用 ----------

    @Test
    void publishAndDisableFollowFixedTransactionalOrder() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "电梯困人处理流程", "第一步：安抚。\n\n## 处置\n\n立即联系维保。");

        // 发布：DRAFT 修订版 1 → PUBLISHED；页面 version 0→1。
        JsonNode published = publish(admin, id);
        assertEquals("PUBLISHED", published.get("status").asText());
        assertEquals("1", published.get("version").asText());
        assertNotNull(published.get("publishedVersionId").asText());
        assertTrue(published.get("workingVersionId").isNull());
        assertEquals(1, versionCount(id, "PUBLISHED"), "I1：每页仅 1 个 PUBLISHED 修订版");
        assertEquals(2, sectionCountForPublished(id), "导言 + 标题章节：发布修订版必须具备确定性章节");

        // 停用（I6）：PUBLISHED → SUPERSEDED，published_version_id 清空，version 1→2。
        JsonNode disabled = disable(admin, id);
        assertEquals("DISABLED", disabled.get("status").asText());
        assertEquals("2", disabled.get("version").asText());
        assertTrue(disabled.get("publishedVersionId").isNull());
        assertEquals(1, versionCount(id, "SUPERSEDED"));
        assertEquals(0, versionCount(id, "PUBLISHED"));
        assertEquals(2, eventCount(id));
    }

    @Test
    void disabledWithoutDraftRepublishClonesLatestSuperseded() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "访客登记制度", "访客须在前台登记并核验身份。");
        publish(admin, id);
        disable(admin, id);

        JsonNode republished = publish(admin, id);
        assertEquals("PUBLISHED", republished.get("status").asText());
        assertEquals("3", republished.get("version").asText(), "停用后重发递增 Lock Version");
        assertEquals("访客登记制度", republished.get("title").asText());
        assertEquals("访客须在前台登记并核验身份。", republished.get("content").asText());
        assertEquals(1, versionCount(id, "PUBLISHED"));
        assertEquals(1, versionCount(id, "SUPERSEDED"));
        assertEquals(0, versionCount(id, "DRAFT"), "克隆修订版在同一事务内直接发布，不留草稿");
        assertEquals(1, sectionCountForPublished(id), "克隆必须同步重建章节");
        assertEquals(3, eventCount(id));
    }

    @Test
    void disableRejectsConcurrentActiveDraft() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "停车管理制度", "旧停车制度。");
        publish(admin, id);
        updateArticle(admin, id, "停车管理制度（新版）", "新停车制度。").andExpect(status().isOk());
        assertEquals(1, versionCount(id, "DRAFT"));

        disable(admin, id);
        assertEquals(1, versionCount(id, "REJECTED"), "I6：活跃工作草稿置 REJECTED");
        assertEquals("ARTICLE_DISABLED", jdbc.queryForObject(
                "SELECT reject_reason FROM knowledge_article_version WHERE article_id=? AND status='REJECTED'",
                String.class, UUID.fromString(id)));

        // 后续发布走 SUPERSEDED 克隆，不会误发已拒绝的草稿内容。
        JsonNode republished = publish(admin, id);
        assertEquals("旧停车制度。", republished.get("content").asText());
    }

    @Test
    void editingDisabledPageKeepsDisabledUntilRepublishAndPublishesDraft() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "访客制度", "旧访客制度。");
        publish(admin, id);
        disable(admin, id);

        // 状态转移表第 4 行：DISABLED + 无草稿 → 创建 DRAFT 工作修订版，页面保持 DISABLED。
        JsonNode edited = readJson(updateArticle(admin, id, "访客制度（新版）", "新访客制度。")
                .andExpect(status().isOk()).andReturn());
        assertEquals("DISABLED", edited.get("status").asText());
        assertEquals("2", edited.get("version").asText(), "编辑停用页不递增 Lock Version");
        assertEquals("DRAFT", edited.get("workingVersionStatus").asText());
        assertEquals("旧访客制度。", edited.get("content").asText(), "对外投影保持最后发布内容");

        // 第 8 行：DISABLED + 存在 DRAFT → 直接发布该草稿（不克隆 SUPERSEDED）。
        JsonNode republished = publish(admin, id);
        assertEquals("PUBLISHED", republished.get("status").asText());
        assertEquals("新访客制度。", republished.get("content").asText());
        assertEquals("3", republished.get("version").asText());
        assertEquals(1, versionCount(id, "PUBLISHED"));
        assertEquals(1, versionCount(id, "SUPERSEDED"));
        assertEquals(0, versionCount(id, "DRAFT"));
    }

    @Test
    void compatPublishRejectsInReviewRevisionUntilApproved() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "收费公示", "旧正文");
        publish(admin, id);
        seedInReviewRevision(id, "待审正文");

        MvcResult conflict = mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/publish")
                        .with(xsrf(admin)))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("STATE_CONFLICT", readJson(conflict).path("code").asText());
        assertEquals("PUBLISHED", jdbc.queryForObject(
                "SELECT status FROM knowledge_article WHERE id=?", String.class, UUID.fromString(id)),
                "兼容发布入口不得绕过审核");
    }

    @Test
    void discardOnlyDraftOnNeverPublishedPageIsRejected() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "临时草稿", "内容");
        assertEquals(409, discard(admin, id, null).andReturn().getResponse().getStatus());
        assertEquals("CANNOT_DISCARD_ONLY_DRAFT", readJson(discard(admin, id, null)
                .andReturn()).path("code").asText());

        publish(admin, id);
        updateArticle(admin, id, "临时草稿（改）", "新内容").andExpect(status().isOk());
        discard(admin, id, "不合规").andExpect(status().isNoContent());
        assertEquals(1, versionCount(id, "REJECTED"));
        JsonNode detail = readJson(mockMvc.perform(get("/api/v1/knowledge/articles/" + id).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(detail.get("workingVersionId").isNull(), "丢弃后释放 I2 槽位");
        assertEquals("1", detail.get("version").asText(), "丢弃工作草稿不递增 Lock Version");
    }

    // ---------- IN_REVIEW 微调 / 批准 / 未落地引用 ----------

    @Test
    void editReviewRevisionKeepsInReviewAndRecomputesSectionsAndWarnings() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "收费公示", "旧正文");
        publish(admin, id);
        UUID versionId = seedInReviewRevision(id, "AI 生成的收费公示正文。");

        JsonNode edited = readJson(mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/working-revision")
                        .with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"收费公示（人工微调）","summary":"摘要",
                                 "contentMd":"# 收费公示\\n\\n## 缴费方式\\n\\n请联系 13800000000 或到 3栋2单元101室 办理。"}
                                """))
                .andExpect(status().isOk()).andReturn());
        assertEquals("IN_REVIEW", edited.get("status").asText());
        assertEquals("LLM_DRAFT", edited.get("sourceKind").asText());
        assertEquals(2, edited.get("revisionNo").asInt());
        assertTrue(edited.get("piiWarnings").toString().contains("PHONE_NUMBER"));
        assertTrue(edited.get("piiWarnings").toString().contains("ROOM_NUMBER"));
        assertEquals(2, jdbc.queryForObject(
                "SELECT count(*) FROM knowledge_section WHERE version_id=?", Integer.class, versionId),
                "微调后重跑确定性切分");
    }

    @Test
    void editReviewRevisionCanFixThenDeleteUnverifiedCitationBeforeApproval() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "停车收费公示", "旧正文");
        publish(admin, id);
        UUID versionId = seedInReviewRevision(id, "临停首小时免费。");
        UUID sourceId = seedSourceDocument("临停首小时免费。");
        seedVerifiedCitation(versionId, sourceId, "错误摘录");
        UUID citationId = jdbc.queryForObject(
                "SELECT id FROM knowledge_citation WHERE version_id = ?", UUID.class, versionId);

        JsonNode fixed = readJson(mockMvc.perform(put("/api/v1/knowledge/articles/" + id
                        + "/working-revision").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"停车收费公示","contentMd":"临停首小时免费。",
                                 "citations":[{"id":"%s","quote":"临停首小时免费。","locator":"第一条"}]}
                                """.formatted(citationId)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(true, fixed.get("citations").get(0).get("verified").asBoolean());

        JsonNode removed = readJson(mockMvc.perform(put("/api/v1/knowledge/articles/" + id
                        + "/working-revision").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"停车收费公示\",\"contentMd\":\"临停首小时免费。\","
                                + "\"citations\":[]}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, removed.get("citations").size());

        JsonNode approved = readJson(mockMvc.perform(post("/api/v1/knowledge/articles/" + id
                        + "/working-revision/approve").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PUBLISHED", approved.get("status").asText());
    }

    @Test
    void approveRejectsUnverifiedCitationUntilExplicitOverride() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "装修押金制度", "旧正文");
        publish(admin, id);
        UUID versionId = seedInReviewRevision(id, "装修押金按每户定额收取。");
        seedCitation(versionId, "装修押金按每户定额收取。");

        MvcResult rejected = mockMvc.perform(post("/api/v1/knowledge/articles/" + id
                        + "/working-revision/approve").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("UNVERIFIED_CITATION", readJson(rejected).path("code").asText());

        mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/working-revision/approve")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrideUnverifiedCitations\":true}"))
                .andExpect(status().isBadRequest());

        JsonNode approved = readJson(mockMvc.perform(post("/api/v1/knowledge/articles/" + id
                        + "/working-revision/approve").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrideUnverifiedCitations\":true,\"overrideReason\":\"来源为纸质制度，已人工核对\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PUBLISHED", approved.get("status").asText());
        assertEquals("装修押金按每户定额收取。", approved.get("content").asText());
        assertEquals(1, versionCount(id, "PUBLISHED"));
        assertEquals(1, versionCount(id, "SUPERSEDED"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_event"
                + " WHERE action='KNOWLEDGE_CITATION_OVERRIDDEN' AND object_id=?",
                Integer.class, UUID.fromString(id)));
    }

    @Test
    void approvePublishesWhenCitationLandsInSourceDocument() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "停车收费公示", "旧正文");
        publish(admin, id);
        UUID versionId = seedInReviewRevision(id, "临停首小时免费，之后每小时 5 元。");
        UUID sourceId = seedSourceDocument("临停首小时免费，之后每小时 5 元。按次结算。");
        seedVerifiedCitation(versionId, sourceId, "临停首小时免费，之后每小时 5 元。");

        JsonNode approved = readJson(mockMvc.perform(post("/api/v1/knowledge/articles/" + id
                        + "/working-revision/approve").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PUBLISHED", approved.get("status").asText());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_event"
                + " WHERE action='KNOWLEDGE_CITATION_OVERRIDDEN' AND object_id=?",
                Integer.class, UUID.fromString(id)));
    }

    @Test
    void approveTreatsCleanedSourceDocumentAsUnverifiedInsteadOfFailing() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "已清理来源制度", "旧正文");
        publish(admin, id);
        UUID versionId = seedInReviewRevision(id, "原件已归档的制度条款。");
        UUID sourceId = seedSourceDocument(null);
        seedVerifiedCitation(versionId, sourceId, "原件已归档的制度条款。");

        MvcResult rejected = mockMvc.perform(post("/api/v1/knowledge/articles/" + id
                        + "/working-revision/approve").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("UNVERIFIED_CITATION", readJson(rejected).path("code").asText(),
                "90 天清理后 extracted_text 为 NULL，必须按未核验处理而不是 500");
    }

    @Test
    void discardRejectsInReviewRevisionAndReleasesSlot() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "待审制度", "旧正文");
        publish(admin, id);
        seedInReviewRevision(id, "待审正文");

        discard(admin, id, "内容不符合制度").andExpect(status().isNoContent());
        assertEquals(1, versionCount(id, "REJECTED"));
        assertEquals("内容不符合制度", jdbc.queryForObject(
                "SELECT reject_reason FROM knowledge_article_version WHERE article_id=? AND status='REJECTED'",
                String.class, UUID.fromString(id)));
        assertEquals("1", jdbc.queryForObject("SELECT version FROM knowledge_article WHERE id=?",
                String.class, UUID.fromString(id)), "丢弃待审修订版不递增 Lock Version");
    }

    @Test
    void publishingActivatesProposedLinksToPublishedCounterpart() throws Exception {
        Auth admin = authenticate();
        String superseded = createArticle(admin, "旧访客制度", "旧正文");
        publish(admin, superseded);
        String replacement = createArticle(admin, "新访客制度", "新正文");
        UUID linkId = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO knowledge_link
                            (id, tenant_id, community_id, from_article_id, to_article_id, relation, status)
                        VALUES (?, ?, ?, ?, ?, 'SUPERSEDES', 'PROPOSED')
                        """,
                linkId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(replacement), UUID.fromString(superseded));

        publish(admin, replacement);
        assertEquals("ACTIVE", jdbc.queryForObject(
                "SELECT status FROM knowledge_link WHERE id=?", String.class, linkId),
                "对端已发布时 PROPOSED 链接随发布转 ACTIVE");
    }

    @Test
    void editingPublishedPageTwiceReusesSingleWorkingRevision() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "门禁制度", "旧正文");
        publish(admin, id);

        JsonNode first = readJson(updateArticle(admin, id, "门禁制度（一）", "正文一")
                .andExpect(status().isOk()).andReturn());
        JsonNode second = readJson(updateArticle(admin, id, "门禁制度（二）", "正文二")
                .andExpect(status().isOk()).andReturn());

        assertEquals(first.get("workingVersionId").asText(), second.get("workingVersionId").asText(),
                "I2：同一页只允许一个活跃工作修订版");
        assertEquals(1, versionCount(id, "DRAFT"));
        assertEquals("1", second.get("version").asText(), "两次编辑均不递增 Lock Version");
        assertEquals("旧正文", second.get("content").asText(), "对外投影保持已发布内容");
    }

    @Test
    void revisionResponseDerivesSourceArchivedFromCleanedDocument() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "归档来源制度", "旧正文");
        publish(admin, id);
        UUID versionId = seedInReviewRevision(id, "原件已清理的条款。");
        UUID sourceId = seedCleanedSourceDocument();
        seedVerifiedCitation(versionId, sourceId, "原件已清理的条款。");

        JsonNode edited = readJson(mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/working-revision")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"归档来源制度（微调）","contentMd":"原件已清理的条款。"}
                                """))
                .andExpect(status().isOk()).andReturn());
        assertTrue(edited.get("citations").get(0).get("sourceArchived").asBoolean(),
                "cleanup_status=DELETED 必须派生 sourceArchived=true");
        assertFalse(edited.get("citations").get(0).get("verified").asBoolean());
    }

    // ---------- I9 受众二次确认与差量审计 ----------

    @Test
    void audienceUpdateRequiresConfirmationAndWritesBeforeAfterDiff() throws Exception {
        Auth admin = authenticate();
        String id = createArticle(admin, "业主装修须知", "正文");

        MvcResult rejected = mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/audiences")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audiences\":[{\"audience\":\"OWNER\"}]}"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("OWNER_EXPOSURE_CONFIRMATION_REQUIRED", readJson(rejected).path("code").asText());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM knowledge_article_audience"
                + " WHERE article_id=? AND audience='OWNER'", Integer.class, UUID.fromString(id)));

        mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/audiences").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audiences\":[{\"audience\":\"OWNER\"}],\"confirmOwnerExposure\":true}"))
                .andExpect(status().isOk());

        Map<String, Object> audit = jdbc.queryForMap("SELECT context::text AS context FROM audit_event"
                + " WHERE action='KNOWLEDGE_AUDIENCE_UPDATED' AND object_id=?",
                UUID.fromString(id));
        String context = String.valueOf(audit.get("context"));
        assertTrue(context.contains("\"before\""), "审计必须包含 before 差量");
        assertTrue(context.contains("\"after\""), "审计必须包含 after 差量");
        assertTrue(context.contains("OWNER"));

        // 仅新增“仅经理可见”的 STAFF（无 allowedRoles）不构成放宽。
        mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/audiences").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audiences\":[{\"audience\":\"OWNER\"},{\"audience\":\"STAFF\"}]}"))
                .andExpect(status().isOk());
        // 为 STAFF 增加内部角色属于放宽 → 必须确认。
        assertEquals(409, mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/audiences")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audiences\":[{\"audience\":\"OWNER\"},"
                                + "{\"audience\":\"STAFF\",\"allowedRoles\":[\"ROLE-002\"]}]}"))
                .andReturn().getResponse().getStatus());
        mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/audiences").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audiences\":[{\"audience\":\"OWNER\"},"
                                + "{\"audience\":\"STAFF\",\"allowedRoles\":[\"ROLE-002\"]}],"
                                + "\"confirmOwnerExposure\":true}"))
                .andExpect(status().isOk());
        // 收窄角色不需要确认。
        mockMvc.perform(put("/api/v1/knowledge/articles/" + id + "/audiences").with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"audiences\":[{\"audience\":\"OWNER\"},{\"audience\":\"STAFF\"}]}"))
                .andExpect(status().isOk());
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM audit_event"
                + " WHERE action='KNOWLEDGE_AUDIENCE_UPDATED' AND object_id=?",
                Integer.class, UUID.fromString(id)));
    }

    // ---------- fixtures ----------

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticate() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", ADMIN_USERNAME, "password", ADMIN_PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        String session = cookie(result, "SESSION");
        String xsrf = cookie(result, "XSRF-TOKEN");
        return new Auth(session, xsrf);
    }

    private static String cookie(MvcResult result, String name) {
        Cookie cookie = result.getResponse().getCookie(name);
        assertNotNull(cookie, "登录响应缺少 Cookie: " + name);
        return cookie.getValue();
    }

    private RequestPostProcessor xsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId()),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken());
            return request;
        };
    }

    private String createArticle(Auth admin, String title, String content) throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/knowledge/articles")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("title", title, "content", content))))
                .andExpect(status().isCreated()).andReturn();
        return readJson(created).get("id").asText();
    }

    private ResultActions updateArticle(Auth admin, String id, String title, String content) throws Exception {
        return mockMvc.perform(put("/api/v1/knowledge/articles/" + id).with(xsrf(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("title", title, "content", content))));
    }

    private JsonNode publish(Auth admin, String id) throws Exception {
        return readJson(mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/publish")
                .with(xsrf(admin))).andExpect(status().isOk()).andReturn());
    }

    private JsonNode disable(Auth admin, String id) throws Exception {
        return readJson(mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/disable")
                .with(xsrf(admin))).andExpect(status().isOk()).andReturn());
    }

    private ResultActions discard(Auth admin, String id, String reason) throws Exception {
        var request = delete("/api/v1/knowledge/articles/" + id + "/working-revision").with(xsrf(admin));
        if (reason != null) {
            request = request.param("reason", reason);
        }
        return mockMvc.perform(request);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        result.getResponse().setCharacterEncoding(StandardCharsets.UTF_8.name());
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    /** 直接落库一个 IN_REVIEW（LLM_DRAFT）工作修订版，模拟策展提案入口（后续票实现）。 */
    private UUID seedInReviewRevision(String articleId, String content) {
        UUID versionId = UUID.randomUUID();
        int next = jdbc.queryForObject("SELECT coalesce(max(version_no),0)+1 FROM knowledge_article_version"
                + " WHERE article_id=?", Integer.class, UUID.fromString(articleId));
        UUID createdBy = jdbc.queryForObject("SELECT id FROM internal_account WHERE username=?",
                UUID.class, ADMIN_USERNAME);
        jdbc.update("""
                        INSERT INTO knowledge_article_version
                            (id, tenant_id, community_id, article_id, version_no, title, content_md,
                             content_hash, status, source_kind, created_by, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, '待审修订版', ?, ?, 'IN_REVIEW', 'LLM_DRAFT', ?, NOW(), NOW())
                        """,
                versionId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(articleId), next, content, "0".repeat(64), createdBy);
        return versionId;
    }

    private void seedCitation(UUID versionId, String quote) {
        jdbc.update("""
                        INSERT INTO knowledge_citation
                            (id, tenant_id, community_id, version_id, section_id, source_type,
                             source_ref_id, source_ref_text, locator, quote, verified)
                        VALUES (?, ?, ?, ?, NULL, 'IMPORT_DOCUMENT', NULL, '纸质制度', '第 3 页', ?, FALSE)
                        """,
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                versionId, quote);
    }

    private UUID seedSourceDocument(String extractedText) {
        UUID sourceId = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO knowledge_source_document
                            (id, tenant_id, community_id, source_format, extracted_text, imported_by,
                             imported_at, cleanup_status)
                        VALUES (?, ?, ?, 'text', ?, ?, NOW(), 'NOT_APPLICABLE')
                        """,
                sourceId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                extractedText, jdbc.queryForObject("SELECT id FROM internal_account WHERE username=?",
                        UUID.class, ADMIN_USERNAME));
        return sourceId;
    }

    /** 已执行 90 天原件清理的来源文档（cleanup_status=DELETED，extracted_text=NULL）。 */
    private UUID seedCleanedSourceDocument() {
        UUID sourceId = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO knowledge_source_document
                            (id, tenant_id, community_id, import_claim_token, source_format, file_sha256,
                             file_size_bytes, object_key, extracted_text, imported_by, imported_at,
                             original_expires_at, cleanup_status)
                        VALUES (?, ?, ?, gen_random_uuid(), 'pdf', repeat('a', 64), 1024, ?,
                                NULL, ?, NOW(), NOW() + interval '90 days', 'DELETED')
                        """,
                sourceId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                "knowledge-import/cleaned/" + sourceId,
                jdbc.queryForObject("SELECT id FROM internal_account WHERE username=?",
                        UUID.class, ADMIN_USERNAME));
        return sourceId;
    }

    private void seedVerifiedCitation(UUID versionId, UUID sourceId, String quote) {
        jdbc.update("""
                        INSERT INTO knowledge_citation
                            (id, tenant_id, community_id, version_id, section_id, source_type,
                             source_ref_id, source_ref_text, locator, quote, verified)
                        VALUES (?, ?, ?, ?, NULL, 'IMPORT_DOCUMENT', ?, '停车收费公示', '第 1 段', ?, FALSE)
                        """,
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                versionId, sourceId, quote);
    }

    // ---------- assertions ----------

    private int versionCount(String articleId, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM knowledge_article_version"
                + " WHERE article_id=? AND status=?", Integer.class, UUID.fromString(articleId), status);
    }

    private int sectionCountForPublished(String articleId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM knowledge_section s
                  JOIN knowledge_article_version v ON v.id = s.version_id
                 WHERE v.article_id = ? AND v.status = 'PUBLISHED'
                """, Integer.class, UUID.fromString(articleId));
    }

    private int eventCount(String articleId) {
        return jdbc.queryForObject("SELECT count(*) FROM knowledge_article_event WHERE article_id=?",
                Integer.class, UUID.fromString(articleId));
    }
}
