package com.propertyagent.server.knowledge;

import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
        // 业务表（FORCE RLS）：夹具由超级用户写入（与 PropertyLedgerIntegrationTest 同哲学）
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

    // ---------- 假设 1：PUBLISHED 编辑回 DRAFT + BR-008 ----------

    @Test
    void editingPublishedArticleReturnsToDraftAndLeavesPublishSet() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createArticle(admin, "装修管理", "内容", "管理");
        publish(admin, id);

        // 编辑已发布条目 → 回 DRAFT + 清空 publishedAt（假设 2 边界）
        MvcResult edited = mockMvc.perform(put("/api/v1/knowledge/articles/" + id)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"装修管理（新版）\",\"content\":\"新内容\",\"category\":\"管理\",\"version\":1}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode afterEdit = readJson(edited);
        assertEquals("DRAFT", afterEdit.get("status").asText());
        assertTrue(afterEdit.get("publishedAt").isNull(), "编辑回 DRAFT 后清空发布时间");

        // BR-008：编辑回 DRAFT 后不在 PUBLISHED 集合（不再可作为 Agent 自动回答依据）
        JsonNode published = listArticles(admin, "PUBLISHED");
        assertEquals(0, published.get("total").asLong(), "编辑回 DRAFT 的条目不得出现在发布集合");

        // 重新发布后再次进入 PUBLISHED 集合
        publish(admin, id);
        JsonNode publishedAgain = listArticles(admin, "PUBLISHED");
        assertEquals(1, publishedAgain.get("total").asLong());
        assertEquals(id, publishedAgain.get("items").get(0).get("id").asText());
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
            var results = knowledgeSearchService.searchPublished(
                    UUID.fromString(SEED_TENANT_ID),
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
            var results = knowledgeSearchService.searchPublished(
                    UUID.fromString(SEED_TENANT_ID), "物业费怎么交", 5);

            assertEquals(1, results.size());
            assertEquals(UUID.fromString(paymentMethodId), results.get(0).articleId());
            assertEquals("物业费缴纳方式说明", results.get(0).title());
            assertTrue(knowledgeSearchService.searchPublished(
                    UUID.fromString(SEED_TENANT_ID), "物业费缴费记录在哪里看", 5).isEmpty());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @Transactional
    void publishedSearchCandidatesBoundCountAndContentLength() {
        String longContent = "物业费" + "说明".repeat(2500);
        for (int index = 0; index < 105; index++) {
            seedJdbc.update(
                    "INSERT INTO knowledge_article (id, tenant_id, community_id, title, content,"
                            + " category, status, version, created_at, updated_at)"
                            + " VALUES (?, ?, ?, ?, ?, '测试', 'PUBLISHED', 0, NOW(), NOW())",
                    UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID),
                    UUID.fromString(SEED_COMMUNITY_ID), "候选-" + index, longContent);
        }

        setTestContext();
        try {
            List<KnowledgeArticle> candidates = repository.findPublishedSearchCandidates(
                    UUID.fromString(SEED_TENANT_ID), 100, 4000);

            assertEquals(100, candidates.size());
            assertTrue(candidates.stream().allMatch(article -> article.getContent().length() <= 4000));
        } finally {
            SecurityContextHolder.clearContext();
        }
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

    // ---------- TEST-SM-002：乐观锁并发冲突（服务端防御，契约无 If-Match） ----------

    @Test
    @Transactional
    void optimisticLockConflictReturnsZeroRows() throws Exception {
        // 契约 UpdateRequest 无 version（与 P003-M2-4 updateOwnerAccount 同哲学，登记为观察）；
        // 乐观锁由服务端读取时版本作为 updateById 条件，并发窗口后提交者 0 行 → service 抛 409。
        // Repository 层验证底层语义（HTTP 层无 version 参数无法稳定构造并发窗口）。
        // 注意：同一事务内 MyBatis 一级缓存会复用相同查询对象，第二个"并发操作者"实体必须
        // 由 seedJdbc 独立构造（避免拿到同一引用导致 version 被前一次更新回填）。
        UUID articleId = UUID.randomUUID();
        seedJdbc.update(
                "INSERT INTO knowledge_article (id, tenant_id, community_id, title, content,"
                        + " category, status, version) VALUES (?, ?, ?, '并发测试', '内容', '测试', 'DRAFT', 0)",
                articleId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));

        setTestContext();
        KnowledgeArticle first = repository.findArticleById(UUID.fromString(SEED_TENANT_ID), articleId).orElseThrow();
        assertEquals(Long.valueOf(0), first.getVersion(), "创建后 version=0");

        // 并发操作者 B：同样基于 version=0 的实体（独立构造，模拟另一人读到旧版本）
        KnowledgeArticle second = new KnowledgeArticle();
        second.setId(articleId);
        second.setVersion(0L);
        second.setTitle("后提交者");
        second.setUpdatedAt(Instant.now());

        first.setTitle("先提交者");
        first.setUpdatedAt(Instant.now());
        assertEquals(1, repository.updateArticle(first), "先提交者成功（version→1）");

        assertEquals(0, repository.updateArticle(second), "后提交者版本冲突 0 行");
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
        MvcResult result = mockMvc.perform(post("/api/v1/knowledge/articles")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"content\":\"" + content
                                + "\",\"category\":\"" + category + "\"}"))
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
