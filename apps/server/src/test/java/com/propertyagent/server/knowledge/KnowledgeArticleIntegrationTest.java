package com.propertyagent.server.knowledge;

import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.shared.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import jakarta.servlet.http.Cookie;
import io.minio.MinioClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识库集成测试（TEST-KB-001 功能 + TEST-SM-002 状态机 + TEST-SM-003 事件审计，
 * P004-M3-1 步骤 3）。
 *
 * <p>Testcontainers + Spring Boot Test + MockMvc，真实 application_role 连接：
 * 创建→编辑（版本递增/回 DRAFT）→发布→停用→重新发布全生命周期；非法转换 409、
 * 版本过期 409、不存在 404；ROLE-004 知识库负向 403（假设 1）；BR-008 仅
 * PUBLISHED 语义（编辑回 DRAFT 后不在发布集合中）。事件表用容器超级用户
 * 直接断言（事件只追加）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeArticleIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String ADMIN_PASSWORD = "Admin@2026";
    private static final String REPAIR_USERNAME = "seed-repair";
    private static final String REPAIR_PASSWORD = "Repair@2026";

    private static final Map<String, String> HASH_CACHE = new ConcurrentHashMap<>();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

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

    @Autowired
    private KnowledgeArticleRepository repository;

    @Autowired
    private KnowledgeSearchService knowledgeSearchService;

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        // 业务表（FORCE RLS）：夹具由超级用户写入（与 PropertyLedgerIntegrationTest 同哲学）。
        // P018：先清子表并按 FK 依赖顺序解除 published_version_id 引用。
        seedJdbc.update("DELETE FROM knowledge_citation");
        seedJdbc.update("DELETE FROM knowledge_section");
        seedJdbc.update("DELETE FROM knowledge_article_audience");
        seedJdbc.update("DELETE FROM knowledge_link");
        seedJdbc.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        seedJdbc.update("DELETE FROM knowledge_article_version");
        seedJdbc.update("DELETE FROM knowledge_article_event");
        seedJdbc.update("DELETE FROM knowledge_article");
        seedJdbc.update("DELETE FROM role_assignment");
        seedJdbc.update("DELETE FROM internal_account");
        seedJdbc.update("DELETE FROM spring_session_attributes");
        seedJdbc.update("DELETE FROM spring_session");

        // 内部账号：ROLE-001 管理员 + ROLE-004 维修
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                ADMIN_USERNAME, "种子管理员", hash(ADMIN_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')",
                UUID.randomUUID(), ADMIN_USERNAME, UUID.fromString(SEED_TENANT_ID));
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                REPAIR_USERNAME, "种子维修", hash(REPAIR_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-004')",
                UUID.randomUUID(), REPAIR_USERNAME, UUID.fromString(SEED_TENANT_ID));
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- TEST-KB-001：全生命周期 + 事件审计（TEST-SM-003） ----------

    @Test
    void createEditPublishDisableRepublishLifecycleWritesEvents() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 创建：201 + DRAFT + version=0
        MvcResult created = mockMvc.perform(post("/api/v1/knowledge/articles")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"电梯困人处理流程\",\"content\":\"第一步…\",\"category\":\"应急\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode article = readJson(created);
        String articleId = article.get("id").asText();
        assertEquals("DRAFT", article.get("status").asText());
        assertEquals("0", article.get("version").asText());
        assertTrue(article.get("publishedAt").isNull() || article.get("publishedAt").isMissingNode(),
                "草稿无发布时间");

        // 编辑：version 0→1，仍 DRAFT
        MvcResult edited = mockMvc.perform(put("/api/v1/knowledge/articles/" + articleId)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"电梯困人处理流程（修订）\",\"content\":\"第二步…\",\"category\":\"应急\",\"version\":0}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode afterEdit = readJson(edited);
        assertEquals("DRAFT", afterEdit.get("status").asText());
        assertEquals("1", afterEdit.get("version").asText());

        // 发布：version 1→2，PUBLISHED + publishedAt 设置；产生 PUBLISHED 事件
        MvcResult published = mockMvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/publish")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode afterPublish = readJson(published);
        assertEquals("PUBLISHED", afterPublish.get("status").asText());
        assertEquals("2", afterPublish.get("version").asText());
        assertNotNull(afterPublish.get("publishedAt").asText(), "发布后必须有发布时间");
        List<Map<String, Object>> publishEvents = queryEvents(articleId);
        assertEquals(1, publishEvents.size(), "首次发布产生一条事件");
        assertEquals("PUBLISHED", publishEvents.get(0).get("action"));
        assertEquals("DRAFT", publishEvents.get(0).get("from_status"));
        assertEquals("PUBLISHED", publishEvents.get(0).get("to_status"));

        // 停用：version 2→3，DISABLED + publishedAt 保留；产生 DISABLED 事件
        MvcResult disabled = mockMvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/disable")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode afterDisable = readJson(disabled);
        assertEquals("DISABLED", afterDisable.get("status").asText());
        assertEquals("3", afterDisable.get("version").asText());
        assertNotNull(afterDisable.get("publishedAt").asText(), "停用保留发布时间（发布历史）");
        List<Map<String, Object>> eventsAfterDisable = queryEvents(articleId);
        assertEquals(2, eventsAfterDisable.size(), "停用追加一条事件");
        assertEquals("DISABLED", eventsAfterDisable.get(1).get("action"));
        assertEquals("PUBLISHED", eventsAfterDisable.get(1).get("from_status"));
        assertEquals("DISABLED", eventsAfterDisable.get(1).get("to_status"));

        // DISABLED 重新发布：version 3→4，新 PUBLISHED 事件（STATE-KB-001 允许）
        mockMvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/publish")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk());
        List<Map<String, Object>> eventsAfterRepublish = queryEvents(articleId);
        assertEquals(3, eventsAfterRepublish.size(), "重新发布追加第三条事件");
        assertEquals("DISABLED", eventsAfterRepublish.get(2).get("from_status"));
        assertEquals("PUBLISHED", eventsAfterRepublish.get(2).get("to_status"));
    }

    // ---------- TEST-KB-001：分页/筛选/详情 ----------

    @Test
    void listFiltersPaginationAndGetDetail() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id1 = createArticle(admin, "电梯安全", "内容A", "应急");
        String id2 = createArticle(admin, "物业费缴纳", "内容B", "缴费");
        publish(admin, id1);

        // 无 status：默认只含 DRAFT/PUBLISHED（假设 1）
        JsonNode all = listArticles(admin, null);
        assertEquals(2, all.get("total").asLong());
        assertEquals(2, all.get("items").size());

        // status=PUBLISHED 只返回已发布
        JsonNode published = listArticles(admin, "PUBLISHED");
        assertEquals(1, published.get("total").asLong());
        assertEquals(id1, published.get("items").get(0).get("id").asText());

        // status=DISABLED 显式可查
        disable(admin, id1);
        JsonNode disabled = listArticles(admin, "DISABLED");
        assertEquals(1, disabled.get("total").asLong());
        assertEquals(id1, disabled.get("items").get(0).get("id").asText());

        // 无 status 再次查询：DISABLED 条目不再出现（假设 1）
        JsonNode allAfterDisable = listArticles(admin, null);
        assertEquals(1, allAfterDisable.get("total").asLong());
        assertEquals(id2, allAfterDisable.get("items").get(0).get("id").asText());

        // 分页（id1 已 DISABLED，无 status 只含 DRAFT/PUBLISHED → 仅 id2）
        JsonNode paged = listArticles(admin, null, 0, 1);
        assertEquals(1, paged.get("total").asLong());
        assertEquals(1, paged.get("items").size());
        assertEquals(id2, paged.get("items").get(0).get("id").asText());

        // 详情
        MvcResult detail = mockMvc.perform(get("/api/v1/knowledge/articles/" + id2).with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        assertEquals(id2, readJson(detail).get("id").asText());
        assertEquals("物业费缴纳", readJson(detail).get("title").asText());

        // 不存在 404
        mockMvc.perform(get("/api/v1/knowledge/articles/00000000-0000-0000-0000-000000000000")
                        .with(withXsrf(admin)))
                .andExpect(status().isNotFound());
    }

    @Test
    void listFiltersByRevisionStatus() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        // 已发布页 + 活跃 DRAFT 工作修订版（编辑已发布页只写工作草稿）
        String withWorkingDraft = createArticle(admin, "门禁制度", "正文A", "制度");
        publish(admin, withWorkingDraft);
        mockMvc.perform(put("/api/v1/knowledge/articles/" + withWorkingDraft)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"门禁制度（草稿）\",\"content\":\"正文A2\",\"category\":\"制度\"}"))
                .andExpect(status().isOk());

        // 纯已发布页（无活跃工作修订版）
        String publishedClean = createArticle(admin, "消防制度", "正文B", "制度");
        publish(admin, publishedClean);

        JsonNode drafts = listArticlesByRevision(admin, "DRAFT");
        assertEquals(1, drafts.get("total").asLong());
        assertEquals(withWorkingDraft, drafts.get("items").get(0).get("id").asText());

        JsonNode published = listArticlesByRevision(admin, "PUBLISHED");
        assertEquals(1, published.get("total").asLong());
        assertEquals(publishedClean, published.get("items").get(0).get("id").asText());

        JsonNode inReview = listArticlesByRevision(admin, "IN_REVIEW");
        assertEquals(0, inReview.get("total").asLong());

        mockMvc.perform(get("/api/v1/knowledge/articles?revisionStatus=REJECTED").with(withXsrf(admin)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createWithOwnerAudienceRequiresExplicitConfirmation() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String withoutConfirm = "{\"title\":\"业主可见制度\",\"content\":\"正文\","
                + "\"audiences\":[{\"audience\":\"OWNER\"}]}";
        MvcResult rejected = mockMvc.perform(post("/api/v1/knowledge/articles").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content(withoutConfirm))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("OWNER_EXPOSURE_CONFIRMATION_REQUIRED",
                readJson(rejected).path("code").asText());
        assertEquals(0L, seedJdbc.queryForObject(
                "SELECT count(*) FROM knowledge_article WHERE title = '业主可见制度'", Long.class));

        String withConfirm = "{\"title\":\"业主可见制度\",\"content\":\"正文\","
                + "\"audiences\":[{\"audience\":\"OWNER\"}],\"confirmOwnerExposure\":true}";
        MvcResult created = mockMvc.perform(post("/api/v1/knowledge/articles").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content(withConfirm))
                .andExpect(status().isCreated()).andReturn();
        assertEquals(1, readJson(created).path("audiences").size());
        assertEquals("OWNER", readJson(created).path("audiences").get(0).path("audience").asText());
    }

    @Test
    void disabledPageKeepsLastRevisionSummaryAndAliases() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String body = "{\"title\":\"停用摘要制度\",\"content\":\"正文\","
                + "\"summary\":\"停用前摘要\",\"aliases\":[\"停用别名\"]}";
        String articleId = readJson(mockMvc.perform(post("/api/v1/knowledge/articles").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn()).path("id").asText();
        publish(admin, articleId);
        disable(admin, articleId);

        // 停用时被拒绝的并发草稿（version_no=2, REJECTED）不得成为 DISABLED 页的摘要来源。
        seedJdbc.update("""
                INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id,
                    version_no, title, summary, aliases, category, content_md, headings_json,
                    content_hash, status, source_kind, reject_reason)
                VALUES (?, ?, ?, ?, 2, '被拒草稿', '被拒草稿摘要', '{}', '隔离', '被拒正文',
                    '[]'::jsonb, ?, 'REJECTED', 'MANUAL', 'ARTICLE_DISABLED')
                """, UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(articleId), "c".repeat(64));

        JsonNode detail = readJson(mockMvc.perform(get("/api/v1/knowledge/articles/" + articleId)
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("停用前摘要", detail.path("summary").asText());
        assertEquals("停用别名", detail.path("aliases").get(0).asText());

        JsonNode listed = listArticles(admin, "DISABLED");
        JsonNode listedItem = null;
        for (JsonNode item : listed.path("items")) {
            if (articleId.equals(item.path("id").asText())) {
                listedItem = item;
            }
        }
        assertNotNull(listedItem);
        assertEquals("停用前摘要", listedItem.path("summary").asText(),
                "列表与详情必须使用同一非拒绝修订版摘要来源");
    }

    // ---------- TEST-KB-002：管理搜索 keyword/category/组合/边界（P016-B04 11.b，FR-CS-012/BR-035） ----------

    @Test
    void comparesOnlySelectedPublishedVersionsAndNeverInfersPrecedence() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String left = createArticle(admin, "报修时限（甲）", "本规范写明 24 小时。", "报修");
        String right = createArticle(admin, "报修时限（乙）", "本规范写明 48 小时。", "报修");
        publish(admin, left);
        publish(admin, right);

        MvcResult result = compare(admin, left, 1, right, 1)
                .andExpect(status().isOk()).andReturn();
        assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
        JsonNode view = readJson(result);
        assertEquals("MANUAL_CONFIRMATION_REQUIRED", view.path("determination").asText());
        assertNotNull(Instant.parse(view.path("readAt").asText()));
        assertEquals(left, view.path("left").path("id").asText());
        assertEquals("本规范写明 24 小时。", view.path("left").path("content").asText());
        assertEquals("本规范写明 48 小时。", view.path("right").path("content").asText());
        assertEquals(1L, view.path("right").path("version").asLong());
        assertNotNull(Instant.parse(view.path("left").path("publishedAt").asText()));
        compare(admin, left, 1, left, 1).andExpect(status().isBadRequest());
        compare(admin, left, -1, right, 1).andExpect(status().isBadRequest());
    }

    @Test
    void reopenedComparisonVerifiesVisibilityBeforeVersionAndLeaksNeitherSourceOnFailure() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String left = createArticle(admin, "SOP-LEFT-PRIVATE", "OLD-CONTENT", "报修");
        String right = createArticle(admin, "SOP-RIGHT-PRIVATE", "RIGHT-CONTENT", "报修");
        publish(admin, left);
        publish(admin, right);
        compare(admin, left, 1, right, 1).andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/knowledge/articles/" + left).with(withXsrf(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"SOP-LEFT-PRIVATE\",\"content\":\"NEW-CONTENT\",\"category\":\"报修\"}"))
                .andExpect(status().isOk());
        // P018（替代旧假设 2）：编辑已发布页只产生工作草稿，对外发布内容与 Lock Version 不变，
        // 制度对照仍以当前 PUBLISHED 修订版为准，不应误报 404/409。
        assertEquals("OLD-CONTENT", readJson(compare(admin, left, 1, right, 1)
                .andExpect(status().isOk()).andReturn()).path("left").path("content").asText());
        publish(admin, left);
        MvcResult stale = compare(admin, left, 1, right, 1).andExpect(status().isConflict()).andReturn();
        assertEquals("KNOWLEDGE_SOURCE_CHANGED", readJson(stale).path("code").asText());
        assertNoComparisonSources(stale);
        assertEquals("NEW-CONTENT", readJson(compare(admin, left, 2, right, 1)
                .andExpect(status().isOk()).andReturn()).path("left").path("content").asText());
        disable(admin, right);
        assertNoComparisonSources(compare(admin, left, 2, right, 1)
                .andExpect(status().isNotFound()).andReturn());
        assertNoComparisonSources(compare(admin, left, 2, UUID.randomUUID().toString(), 0)
                .andExpect(status().isNotFound()).andReturn());
    }

    @Test
    void comparisonOptionsExposeOnlyPublishedMetadataAndMatchLiteralTitle() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String published = createArticle(admin, "处理_进度 100%", "不可见正文搜索词", "报修");
        publish(admin, published);
        // V9 permits older published records without a publication timestamp or category.
        seedJdbc.update("UPDATE knowledge_article SET published_at=NULL, category=NULL WHERE id=?",
                UUID.fromString(published));
        createArticle(admin, "处理_进度 80%", "草稿", "报修");
        String withdrawn = createArticle(admin, "处理_进度 50%", "停用", "报修");
        publish(admin, withdrawn);
        disable(admin, withdrawn);
        String other = createArticle(admin, "处理x进度", "仅正文含 _ 和 %", "报修");
        publish(admin, other);
        for (String literal : List.of("_", "%")) {
            MvcResult result = mockMvc.perform(get("/api/v1/knowledge/articles/compare-options")
                            .param("keyword", literal).with(withXsrf(admin)))
                    .andExpect(status().isOk()).andReturn();
            assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
            JsonNode options = readJson(result);
            assertEquals(1, options.path("total").asInt());
            assertEquals(1, options.path("items").size());
            assertEquals(published, options.path("items").get(0).path("id").asText());
            assertFalse(options.path("items").get(0).has("content"));
            assertTrue(options.path("items").get(0).path("category").isNull());
            assertTrue(options.path("items").get(0).path("publishedAt").isNull());
        }
        var legacy = readJson(compare(admin, published, 1, other, 1).andExpect(status().isOk()).andReturn());
        assertTrue(legacy.path("left").path("category").isNull());
        assertTrue(legacy.path("left").path("publishedAt").isNull());
        mockMvc.perform(get("/api/v1/knowledge/articles/compare-options").param("limit", "101")
                .with(withXsrf(admin))).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/knowledge/articles/compare-options").param("offset", "-1")
                .with(withXsrf(admin))).andExpect(status().isBadRequest());
        assertEquals(0, readJson(mockMvc.perform(get("/api/v1/knowledge/articles/compare-options")
                        .param("keyword", "不可见正文搜索词").with(withXsrf(admin))).andExpect(status().isOk())
                .andReturn()).path("total").asInt());
    }

    private ResultActions compare(
            Auth auth, String left, long leftVersion, String right, long rightVersion) throws Exception {
        return mockMvc.perform(get("/api/v1/knowledge/articles/compare").with(withXsrf(auth))
                .param("leftId", left).param("leftVersion", Long.toString(leftVersion))
                .param("rightId", right).param("rightVersion", Long.toString(rightVersion)));
    }

    @Test
    void comparisonChecksLiveRoleAndBothScopeKeysEvenWithExistingSession() throws Exception {
        Auth manager = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String left = createArticle(manager, "SOP-LEFT-PRIVATE", "OLD-CONTENT", "报修");
        String right = createArticle(manager, "SOP-RIGHT-PRIVATE", "RIGHT-CONTENT", "报修");
        publish(manager, left);
        publish(manager, right);
        // P018：ROLE-002/003 仅可见 OWNER 或授权 STAFF 的已发布页，显式开放 OWNER 受众。
        grantOwnerAudience(left);
        grantOwnerAudience(right);
        UUID account = seedJdbc.queryForObject("SELECT id FROM internal_account WHERE username=?",
                UUID.class, REPAIR_USERNAME);
        Auth repair = authenticate(REPAIR_USERNAME, REPAIR_PASSWORD);
        compare(repair, left, 1, right, 1).andExpect(status().isForbidden());
        for (String role : List.of("ROLE-002", "ROLE-003")) {
            seedJdbc.update("UPDATE role_assignment SET role=? WHERE account_id=?", role, account);
            Auth reader = authenticate(REPAIR_USERNAME, REPAIR_PASSWORD);
            compare(reader, left, 1, right, 1).andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/knowledge/articles/compare-options").with(withXsrf(reader))
                    .header("X-Expected-Overview-Scope", "old-login-scope")).andExpect(status().isForbidden());
            seedJdbc.update("UPDATE role_assignment SET role='ROLE-004' WHERE account_id=?", account);
            compare(reader, left, 1, right, 1).andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/knowledge/articles/compare-options").with(withXsrf(reader)))
                    .andExpect(status().isForbidden());
        }
        UUID outsider = UUID.randomUUID();
        seedJdbc.update("INSERT INTO tenant (id,name,status) VALUES(?,?,'ACTIVE')", outsider, outsider.toString());
        for (UUID tenant : List.of(UUID.fromString(SEED_TENANT_ID), outsider)) {
            UUID community = UUID.randomUUID();
            seedJdbc.update("INSERT INTO community (id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE')",
                    community, tenant, community.toString());
            UUID foreignId = seedPublishedArticle(tenant, community, "SOP-RIGHT-PRIVATE", "RIGHT-CONTENT");
            assertNoComparisonSources(compare(manager, left, 0, foreignId.toString(), 0)
                    .andExpect(status().isNotFound()).andReturn());
        }
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM assistant_turn", Integer.class));
    }

    /** 为已发布页开放 OWNER 受众（P018 管理端读隔离夹具）。 */
    private void grantOwnerAudience(String articleId) {
        seedJdbc.update("DELETE FROM knowledge_article_audience WHERE article_id=?",
                UUID.fromString(articleId));
        seedJdbc.update("INSERT INTO knowledge_article_audience"
                        + " (tenant_id, community_id, article_id, audience, allowed_roles)"
                        + " VALUES (?, ?, ?, 'OWNER', NULL)",
                UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(articleId));
    }

    /** 跨域 PUBLISHED 夹具：文章 + 修订版 + published_version_id + OWNER 受众。 */
    private UUID seedPublishedArticle(UUID tenant, UUID community, String title, String content) {
        return seedPublishedArticle(tenant, community, title, content, null);
    }

    private UUID seedPublishedArticle(UUID tenant, UUID community, String title, String content,
                                      String category) {
        UUID articleId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        // I3：先以 DRAFT 插入，再在同一夹具内切换到 PUBLISHED 并持有 published_version_id。
        seedJdbc.update("INSERT INTO knowledge_article"
                        + " (id, tenant_id, community_id, slug, title, content, category, status, version,"
                        + " published_at, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', 0, NOW(), NOW(), NOW())",
                articleId, tenant, community, "page-" + versionId.toString().replace("-", "").substring(0, 12),
                title, content, category);
        seedJdbc.update("INSERT INTO knowledge_article_version"
                        + " (id, tenant_id, community_id, article_id, version_no, title, content_md,"
                        + " content_hash, status, source_kind, published_at, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 1, ?, ?, ?, 'PUBLISHED', 'MANUAL', NOW(), NOW(), NOW())",
                versionId, tenant, community, articleId, title, content, "0".repeat(64));
        seedJdbc.update("UPDATE knowledge_article SET status='PUBLISHED', published_version_id=? WHERE id=?",
                versionId, articleId);
        seedJdbc.update("INSERT INTO knowledge_article_audience"
                        + " (tenant_id, community_id, article_id, audience, allowed_roles)"
                        + " VALUES (?, ?, ?, 'OWNER', NULL)", tenant, community, articleId);
        return articleId;
    }

    private void assertNoComparisonSources(MvcResult result) throws Exception {
        String payload = result.getResponse().getContentAsString();
        for (String marker : List.of("SOP-LEFT-PRIVATE", "SOP-RIGHT-PRIVATE", "OLD-CONTENT",
                "NEW-CONTENT", "RIGHT-CONTENT")) {
            assertFalse(payload.contains(marker), "隐藏的标题/正文不能出现在拒绝响应");
        }
    }

    @Test
    void adminKeywordSearchIsLiteralSubstringIncludingSpecialChars() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String idPercent = createArticle(admin, "折扣 100% 说明", "普通正文", "财务");
        String idUnderscore = createArticle(admin, "下划线 a_b 测试", "内容 a_b 字面", "测试");
        String idNoise = createArticle(admin, "aXb 干扰行", "通用说明文字", "测试");
        String idBackslash = createArticle(admin, "反斜杠 back\\slash", "内容 back\\slash 字面", "测试");
        String idTail = createArticle(admin, "尾部反斜杠 tail\\", "内容尾部 tail\\", "测试");

        // % 字面：只命中含 100% 的行（% 不是通配符）
        JsonNode percent = listParams(admin, Map.of("keyword", "100%"));
        assertEquals(1, percent.get("total").asLong());
        assertEquals(idPercent, percent.get("items").get(0).get("id").asText());

        // _ 字面：只命中 a_b（不命中 aXb）
        JsonNode underscore = listParams(admin, Map.of("keyword", "a_b"));
        assertEquals(1, underscore.get("total").asLong());
        assertEquals(idUnderscore, underscore.get("items").get(0).get("id").asText());

        // 反斜杠字面（现状 Agent 转义法在此漏报；管理列表必须命中）
        JsonNode backslash = listParams(admin, Map.of("keyword", "back\\slash"));
        assertEquals(1, backslash.get("total").asLong());
        assertEquals(idBackslash, backslash.get("items").get(0).get("id").asText());

        // 尾部反斜杠字面
        JsonNode tail = listParams(admin, Map.of("keyword", "tail\\"));
        assertEquals(1, tail.get("total").asLong());
        assertEquals(idTail, tail.get("items").get(0).get("id").asText());

        // 大小写不敏感字面子串（正文命中）
        createArticle(admin, "大小写探针", "内容含 ABC 字样", "测试");
        JsonNode cased = listParams(admin, Map.of("keyword", "abc"));
        assertEquals(1, cased.get("total").asLong());
        assertEquals("大小写探针", cased.get("items").get(0).get("title").asText());

        // keyword trim 后纯空白等同未提供
        JsonNode blank = listParams(admin, Map.of("keyword", "   "));
        assertEquals(5 + 1, blank.get("total").asLong());
    }

    @Test
    void adminCategoryFilterIsExactAndEdgeCases() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String idFinance = createArticle(admin, "缴费说明", "内容", "财务");
        // 创建路径 blankToNull：空串 category 归一为 NULL（现状语义，不可被 category 查询命中）
        String idNullCategory = createArticle(admin, "空分类文章", "内容", "");
        createArticle(admin, "大小写文章", "内容", "Finance");
        // 直插空串 category 行（验证"空串精确匹配空串"谓词语义）
        seedPublishedArticle(UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                "空串分类行", "内容", "");

        // 精确匹配
        JsonNode finance = listParams(admin, Map.of("category", "财务"));
        assertEquals(1, finance.get("total").asLong());
        assertEquals(idFinance, finance.get("items").get(0).get("id").asText());

        // 空串精确匹配空串存储值（不是"无过滤"，也不匹配 NULL）
        JsonNode empty = listParams(admin, Map.of("category", ""));
        assertEquals(1, empty.get("total").asLong());
        assertEquals("空串分类行", empty.get("items").get(0).get("title").asText());

        // NULL category（创建时 blankToNull 归一）不可被任何 category 值命中
        JsonNode nullProbe = listParams(admin, Map.of("category", "财务", "keyword", "空分类文章"));
        assertEquals(0, nullProbe.get("total").asLong());
        assertTrue(idNullCategory != null && !idNullCategory.isEmpty());

        // 未知分类：200、total=0、items=[]
        JsonNode unknown = listParams(admin, Map.of("category", "不存在分类"));
        assertEquals(0, unknown.get("total").asLong());
        assertEquals(0, unknown.get("items").size());

        // 大小写保留：Finance 不等于 财务，与 大小写文章 精确一致
        JsonNode cased = listParams(admin, Map.of("category", "Finance"));
        assertEquals(1, cased.get("total").asLong());
        assertEquals("大小写文章", cased.get("items").get(0).get("title").asText());

        // 64 字符合法 / 65 字符 400
        String ok64 = "c".repeat(64);
        createArticle(admin, "长度边界", "内容", ok64);
        JsonNode at64 = listParams(admin, Map.of("category", ok64));
        assertEquals(1, at64.get("total").asLong());
        JsonNode over65 = listParamsExpect400(admin, Map.of("category", "c".repeat(65)));
        assertValidationProblem(over65);
    }

    @Test
    void adminSearchCombinedPredicateTitleOrContentAndStableOrder() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        // 标题/正文括号 OR 语义：keyword 命中标题或正文
        String idTitle = createArticle(admin, "电梯困人处理", "无关正文", "应急");
        String idContent = createArticle(admin, "无关标题", "正文讲电梯困人应对", "应急");
        createArticle(admin, "不相关文章", "无关内容", "应急");

        JsonNode either = listParams(admin, Map.of("keyword", "电梯困人", "category", "应急"));
        assertEquals(2, either.get("total").asLong());

        // keyword AND category AND status 组合：status 过滤后 total 一致
        publish(admin, idTitle);
        JsonNode combined = listParams(admin, Map.of("keyword", "电梯困人", "category", "应急", "status", "PUBLISHED"));
        assertEquals(1, combined.get("total").asLong());
        assertEquals(idTitle, combined.get("items").get(0).get("id").asText());

        // 同 updated_at 时按 id ASC 稳定排序（超级用户改写相同 updated_at）
        seedJdbc.update("UPDATE knowledge_article SET updated_at = '2026-01-01 00:00:00+00'");
        JsonNode ordered = listParams(admin, Map.of());
        long total = ordered.get("total").asLong();
        assertEquals(3, total);
        String prevId = null;
        for (int i = 0; i < ordered.get("items").size(); i++) {
            String id = ordered.get("items").get(i).get("id").asText();
            if (prevId != null) {
                assertTrue(prevId.compareTo(id) < 0, "同 updated_at 必须按 id ASC 稳定排序");
            }
            prevId = id;
        }
    }

    @Test
    void adminSearchPaginationEdgesAndValidationErrors() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        createArticle(admin, "文章一", "内容", "分类");
        createArticle(admin, "文章二", "内容", "分类");

        // 超 total 空页保留真实 total
        JsonNode beyond = listParams(admin, Map.of("offset", "10", "limit", "20"));
        assertEquals(2, beyond.get("total").asLong());
        assertEquals(0, beyond.get("items").size());

        // limit 边界 1/100 合法
        assertEquals(1, listParams(admin, Map.of("limit", "1")).get("items").size());
        assertEquals(2, listParams(admin, Map.of("limit", "100")).get("total").asLong());

        // 非法参数：一律固定安全 400（code=VALIDATION_FAILED、固定 detail、无查询词/SQL）
        for (Map<String, String> bad : List.of(
                Map.of("offset", "-1"),
                Map.of("offset", "abc"),
                Map.of("offset", "99999999999999999999"),
                Map.of("limit", "0"),
                Map.of("limit", "101"),
                Map.of("limit", "1.5"),
                Map.of("status", ""),
                Map.of("status", "NOT_A_STATUS"))) {
            JsonNode problem = listParamsExpect400(admin, bad);
            assertValidationProblem(problem);
        }

        // 400 响应不得回显查询词/rejectedValue
        JsonNode echoProbe = listParamsExpect400(
                admin, Map.of("keyword", "探针检索词XYZ", "status", "BAD_STATUS"));
        String body = echoProbe.toString();
        assertTrue(!body.contains("探针检索词XYZ"), "400 响应不得回显查询词");
        assertTrue(!body.contains("BAD_STATUS"), "400 响应不得回显 rejectedValue");
    }

    private void assertValidationProblem(JsonNode problem) {
        assertEquals("VALIDATION_FAILED", problem.get("code").asText());
        assertEquals("知识列表查询参数无效", problem.get("detail").asText());
    }

    /** 按字面参数发起列表查询（MockMvc param 直接传解码后字面值，模拟容器语义）。 */
    private JsonNode listParams(Auth admin, Map<String, String> params) throws Exception {
        var request = get("/api/v1/knowledge/articles").with(withXsrf(admin));
        params.forEach(request::param);
        return readJson(mockMvc.perform(request).andExpect(status().isOk()).andReturn());
    }

    private JsonNode listParamsExpect400(Auth admin, Map<String, String> params) throws Exception {
        var request = get("/api/v1/knowledge/articles").with(withXsrf(admin));
        params.forEach(request::param);
        MvcResult result = mockMvc.perform(request).andExpect(status().isBadRequest()).andReturn();
        return readJson(result);
    }

    // ---------- P018 STATE-KB-001：编辑已发布页不改变对外发布内容（替代旧假设 2） ----------

    @Test
    void editingPublishedArticleKeepsPublishedContentAndDoesNotBumpLockVersion() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createArticle(admin, "装修管理", "旧正文", "管理");
        publish(admin, id);

        // 编辑已发布页：只创建唯一工作草稿，页面仍 PUBLISHED、投影内容与 Lock Version 均不变。
        MvcResult edited = mockMvc.perform(put("/api/v1/knowledge/articles/" + id)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"装修管理（新版）\",\"content\":\"新正文\",\"category\":\"管理\"}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode afterEdit = readJson(edited);
        assertEquals("PUBLISHED", afterEdit.get("status").asText());
        assertEquals("1", afterEdit.get("version").asText(), "I8：工作草稿不扰动 Lock Version");
        assertEquals("装修管理", afterEdit.get("title").asText(), "对外标题仍为已发布修订版");
        assertEquals("旧正文", afterEdit.get("content").asText(), "对外正文仍为已发布修订版");
        assertFalse(afterEdit.get("workingVersionId").isNull(), "存在活跃工作草稿");
        assertEquals("DRAFT", afterEdit.get("workingVersionStatus").asText());

        // BR-008：编辑期间页面仍在 PUBLISHED 集合，客服不失去依据。
        JsonNode published = listArticles(admin, "PUBLISHED");
        assertEquals(1, published.get("total").asLong());

        // 发布工作草稿：对外投影切换为新内容并递增 Lock Version。
        MvcResult republished = mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/publish")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode afterPublish = readJson(republished);
        assertEquals("PUBLISHED", afterPublish.get("status").asText());
        assertEquals("2", afterPublish.get("version").asText());
        assertEquals("装修管理（新版）", afterPublish.get("title").asText());
        assertEquals("新正文", afterPublish.get("content").asText());
        assertTrue(afterPublish.get("workingVersionId").isNull(), "发布后释放活跃工作草稿槽位");
    }

    @Test
    void editingAfterReviewRevisionReturnsWorkingRevisionInReview() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createArticle(admin, "门禁制度", "正文", "管理");
        publish(admin, id);
        // 直接构造 IN_REVIEW 工作修订版（策展提案入口在后续票实现）。
        UUID articleUuid = UUID.fromString(id);
        UUID versionId = UUID.randomUUID();
        seedJdbc.update("INSERT INTO knowledge_article_version"
                        + " (id, tenant_id, community_id, article_id, version_no, title, content_md,"
                        + " content_hash, status, source_kind, created_by, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 2, '门禁制度（AI）', 'AI 正文', ?, 'IN_REVIEW', 'LLM_DRAFT',"
                        + " (SELECT id FROM internal_account WHERE username=?), NOW(), NOW())",
                versionId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                articleUuid, "a".repeat(64), ADMIN_USERNAME);

        MvcResult conflict = mockMvc.perform(put("/api/v1/knowledge/articles/" + id)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"门禁制度（人工）\",\"content\":\"人工正文\"}"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("WORKING_REVISION_IN_REVIEW", readJson(conflict).path("code").asText());
    }

    @Test
    void naturalLanguageSearchReturnsOnlyRelevantPublishedArticle() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String billingId = createArticle(admin, "UAT-物业费计费说明",
                "物业费按已启用收费标准和房屋面积计算，到期后按规定提醒。", "缴费");
        publish(admin, billingId);
        String repairId = createArticle(admin, "UAT-普通漏水报修处理",
                "普通漏水报修需要记录房屋和漏水位置。", "报修");
        publish(admin, repairId);
        String parkingId = createArticle(admin, "UAT-停车收费标准",
                "停车收费标准按车辆类型计算，到期后需要续费。", "停车");
        publish(admin, parkingId);
        createArticle(admin, "未发布物业费草稿",
                "物业费收费标准仅供草稿测试。", "缴费");

        setTestContext();
        try {
            var results = knowledgeSearchService.searchPublished(internalStaffScope(),
                    "我是 A 栋 101 的业主，想咨询物业费收费标准和到期后的处理办法。", 5);

            assertEquals(1, results.size());
            assertEquals(UUID.fromString(billingId), results.get(0).articleId());
            assertEquals("UAT-物业费计费说明", results.get(0).title());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void shortChinesePaymentQuestionReturnsPaymentMethodArticle() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String paymentMethodId = createArticle(admin, "物业费缴纳方式说明",
                "物业费可通过以下方式缴纳，具体渠道以账单说明为准。", "缴费");
        publish(admin, paymentMethodId);
        String billingId = createArticle(admin, "物业费计费说明",
                "物业费按收费标准和房屋面积计算，到期后按规定提醒。", "缴费");
        publish(admin, billingId);
        String parkingId = createArticle(admin, "停车费缴纳方式",
                "停车费可以在线下服务中心缴纳。", "停车");
        publish(admin, parkingId);

        setTestContext();
        try {
            var results = knowledgeSearchService.searchPublished(internalStaffScope(), "物业费怎么交", 5);

            assertEquals(1, results.size());
            assertEquals(UUID.fromString(paymentMethodId), results.get(0).articleId());
            assertEquals("物业费缴纳方式说明", results.get(0).title());
            assertTrue(knowledgeSearchService.searchPublished(
                    internalStaffScope(), "物业费缴费记录在哪里看", 5).isEmpty());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @Transactional
    void publishedSearchCandidatesBoundCountAndContentLength() {
        String longContent = "物业费" + "说明".repeat(2500);
        for (int index = 0; index < 105; index++) {
            seedPublishedArticle(UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                    "候选-" + index, longContent);
        }

        setTestContext();
        try {
            List<KnowledgeArticle> candidates = repository.findPublishedSearchCandidates(
                    internalStaffScope(), 100, 4000);

            assertEquals(100, candidates.size());
            assertTrue(candidates.stream().allMatch(article -> article.getContent().length() <= 4000));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void customerServiceScopeExcludesInternalAudiencePages() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String ownerPage = createArticle(admin, "业主可见制度", "业主装修须知内容", null);
        publish(admin, ownerPage);
        grantOwnerAudience(ownerPage);
        String staffPage = createArticle(admin, "员工内部制度", "业主装修须知内容", null);
        publish(admin, staffPage);

        setTestContext();
        try {
            var results = knowledgeSearchService.searchPublished(
                    WikiScope.customerService(UUID.fromString(SEED_TENANT_ID),
                            UUID.fromString(SEED_COMMUNITY_ID)),
                    "业主装修须知内容", 5);
            assertEquals(1, results.size(), "客服仅可检索 OWNER 受众页");
            assertEquals(UUID.fromString(ownerPage), results.get(0).articleId());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** P017-T10 员工助手检索范围：ROLE-001 可见 OWNER/STAFF/REPAIR/COLLECTION。 */
    private WikiScope internalStaffScope() {
        return WikiScope.internalStaff(UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), Set.of("ROLE-001"));
    }

    // ---------- TEST-SM-002：状态机负向 + 版本冲突 ----------

    @Test
    void invalidTransitionsAndVersionConflictReturn409() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createArticle(admin, "门禁使用", "内容", "管理");

        // DRAFT 直接停用：409 STATE_CONFLICT
        mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/disable").with(withXsrf(admin)))
                .andExpect(status().isConflict());

        publish(admin, id);

        // PUBLISHED 重复发布：409 STATE_CONFLICT
        mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/publish").with(withXsrf(admin)))
                .andExpect(status().isConflict());

        // 不存在条目 publish/disable/update/get：404
        mockMvc.perform(post("/api/v1/knowledge/articles/00000000-0000-0000-0000-000000000000/publish")
                        .with(withXsrf(admin)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/knowledge/articles/00000000-0000-0000-0000-000000000000/disable")
                        .with(withXsrf(admin)))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/v1/knowledge/articles/00000000-0000-0000-0000-000000000000")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"content\":\"y\"}"))
                .andExpect(status().isNotFound());
    }

    // ---------- 假设 1：ROLE-004 知识库负向 403 ----------

    @Test
    void role004CannotAccessKnowledgeBase() throws Exception {
        Auth repair = authenticate(REPAIR_USERNAME, REPAIR_PASSWORD);
        mockMvc.perform(get("/api/v1/knowledge/articles").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/knowledge/articles").with(withXsrf(repair))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"content\":\"y\"}"))
                .andExpect(status().isForbidden());
    }

    // ---------- 辅助 ----------

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticate(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(sessionIdFrom(result), xsrf.getValue());
    }

    private String createArticle(Auth admin, String title, String content, String category) throws Exception {
        java.util.Map<String, String> payload = new java.util.HashMap<>();
        payload.put("title", title);
        payload.put("content", content);
        payload.put("category", category);
        MvcResult result = mockMvc.perform(post("/api/v1/knowledge/articles")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated()).andReturn();
        return readJson(result).get("id").asText();
    }

    private void publish(Auth admin, String articleId) throws Exception {
        mockMvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/publish").with(withXsrf(admin)))
                .andExpect(status().isOk());
    }

    private void disable(Auth admin, String articleId) throws Exception {
        mockMvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/disable").with(withXsrf(admin)))
                .andExpect(status().isOk());
    }

    private JsonNode listArticlesByRevision(Auth admin, String revisionStatus) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/knowledge/articles?revisionStatus=" + revisionStatus)
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private JsonNode listArticles(Auth admin, String status) throws Exception {
        String url = "/api/v1/knowledge/articles";
        if (status != null) {
            url += "?status=" + status;
        }
        MvcResult result = mockMvc.perform(get(url).with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private JsonNode listArticles(Auth admin, String status, long offset, int limit) throws Exception {
        String url = "/api/v1/knowledge/articles?offset=" + offset + "&limit=" + limit;
        if (status != null) {
            url += "&status=" + status;
        }
        MvcResult result = mockMvc.perform(get(url).with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    /** 事件表断言：容器超级用户直查（事件只追加，不经过应用层查询）。 */
    private List<Map<String, Object>> queryEvents(String articleId) {
        return seedJdbc.queryForList(
                "SELECT action, from_status, to_status, version FROM knowledge_article_event"
                        + " WHERE article_id = ? ORDER BY occurred_at",
                UUID.fromString(articleId));
    }

    /** 注入可信租户上下文（Repository 层直测需 SecurityContext 供 TenantSqlInterceptor 注入 GUC）。 */
    private void setTestContext() {
        var auth = new UsernamePasswordAuthenticationToken("seed-admin", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(
                UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID), UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private static String sessionIdFrom(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("SESSION");
        assertNotNull(cookie, "响应必须带 SESSION cookie");
        return cookie.getValue();
    }

    private static Cookie session(String sessionId) {
        return new Cookie("SESSION", sessionId);
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(session(auth.sessionId), new Cookie("XSRF-TOKEN", auth.xsrfToken));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken);
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
