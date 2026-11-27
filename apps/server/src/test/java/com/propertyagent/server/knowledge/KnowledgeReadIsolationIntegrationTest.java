package com.propertyagent.server.knowledge;

import io.minio.MinioClient;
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
import java.util.HashSet;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端知识读隔离集成测试（P018 §5.1，Ticket 01 验收 4/5）。
 *
 * <p>Testcontainers + 真实 {@code application_role} 连接 + MockMvc 真实登录会话：
 * {@code ROLE-001} 可见本小区全量页与草稿；{@code ROLE-002/003} 按库内活角色并集
 * 仅见授权 {@code PUBLISHED} 页，{@code ?status=DRAFT|DISABLED} 返回 200 空列表，
 * 无权详情与制度对照一律 404（隐藏目标存在性）。夹具由容器超级用户写入
 * （业务表 FORCE RLS，与 {@code KnowledgeArticleIntegrationTest} 同哲学）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeReadIsolationIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    private static final String MANAGER_USERNAME = "iso-manager";
    private static final String OWNER_ROLE_USERNAME = "iso-owner-role";
    private static final String THIRD_USERNAME = "iso-third";
    private static final String PASSWORD = "Iso@2026";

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

    /** MinIO mock：知识文档导入链路依赖的 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    /** A1：OWNER 受众，三个账号都可见。 */
    private UUID ownerPage;
    /** A2：STAFF 受众且 allowed_roles 为 NULL，仅 ROLE-001 可见。 */
    private UUID managerOnlyPage;
    /** A3：STAFF 受众，allowed_roles {ROLE-002}。 */
    private UUID ownerRolePage;
    /** A4：STAFF 受众，allowed_roles {ROLE-003}。 */
    private UUID thirdRolePage;
    /** D1：DRAFT 页（STAFF NULL 受众），仅 ROLE-001 可见。 */
    private UUID draftPage;
    /** X1：DISABLED 页（STAFF NULL 受众），仅 ROLE-001 显式查询可见。 */
    private UUID disabledPage;

    @BeforeEach
    void seedFixture() {
        // 业务表（FORCE RLS）：夹具由超级用户写入。DELETE 顺序兼顾双向外键：
        // knowledge_article.published_version_id → knowledge_article_version，且
        // knowledge_article_version.article_id → knowledge_article（I3/I4）。
        seedJdbc.update("DELETE FROM knowledge_citation");
        seedJdbc.update("DELETE FROM knowledge_section");
        seedJdbc.update("DELETE FROM knowledge_link");
        seedJdbc.update("DELETE FROM knowledge_article_source_link");
        seedJdbc.update("DELETE FROM knowledge_source_document");
        seedJdbc.update("DELETE FROM knowledge_article_audience");
        seedJdbc.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        seedJdbc.update("DELETE FROM knowledge_article_version");
        seedJdbc.update("DELETE FROM knowledge_article_event");
        seedJdbc.update("DELETE FROM knowledge_article");
        seedJdbc.update("DELETE FROM role_assignment");
        seedJdbc.update("DELETE FROM internal_account");
        seedJdbc.update("DELETE FROM spring_session_attributes");
        seedJdbc.update("DELETE FROM spring_session");

        seedAccount(MANAGER_USERNAME, "隔离经理", "ROLE-001");
        seedAccount(OWNER_ROLE_USERNAME, "隔离二号角色", "ROLE-002");
        seedAccount(THIRD_USERNAME, "隔离三号角色", "ROLE-003");

        ownerPage = seedPublishedPage("page-iso-1", "隔离-业主通用说明", "OWNER", null);
        managerOnlyPage = seedPublishedPage("page-iso-2", "隔离-经理内部说明", "STAFF", null);
        ownerRolePage = seedPublishedPage("page-iso-3", "隔离-二号角色说明", "STAFF", "ROLE-002");
        thirdRolePage = seedPublishedPage("page-iso-4", "隔离-三号角色说明", "STAFF", "ROLE-003");
        draftPage = seedPage("page-iso-5", "隔离-草稿说明", "DRAFT", "DRAFT", "STAFF", null);
        disabledPage = seedPage("page-iso-6", "隔离-停用说明", "DISABLED", "SUPERSEDED", "STAFF", null);
    }

    // ---------- 列表可见性 ----------

    @Test
    void role002ListSeesOnlyOwnerAudienceAndOwnStaffRolePages() throws Exception {
        Auth reader = authenticate(OWNER_ROLE_USERNAME);

        JsonNode all = list(reader, null);
        assertEquals(2, all.path("total").asLong());
        assertEquals(Set.of(ownerPage.toString(), ownerRolePage.toString()), itemIds(all));

        // 非 ROLE-001 请求草稿/停用筛选：200 空列表，不泄漏存在性。
        JsonNode drafts = list(reader, "DRAFT");
        assertEquals(0, drafts.path("total").asLong());
        assertEquals(0, drafts.path("items").size());

        JsonNode disabled = list(reader, "DISABLED");
        assertEquals(0, disabled.path("total").asLong());
        assertEquals(0, disabled.path("items").size());
    }

    @Test
    void role003ListSeesOnlyOwnerAudienceAndOwnStaffRolePages() throws Exception {
        Auth reader = authenticate(THIRD_USERNAME);

        JsonNode all = list(reader, null);
        assertEquals(2, all.path("total").asLong());
        assertEquals(Set.of(ownerPage.toString(), thirdRolePage.toString()), itemIds(all));
    }

    @Test
    void managerListSeesEveryPageExceptDisabledByDefault() throws Exception {
        Auth manager = authenticate(MANAGER_USERNAME);

        JsonNode all = list(manager, null);
        assertEquals(5, all.path("total").asLong());
        assertEquals(Set.of(ownerPage.toString(), managerOnlyPage.toString(), ownerRolePage.toString(),
                thirdRolePage.toString(), draftPage.toString()), itemIds(all));

        JsonNode disabled = list(manager, "DISABLED");
        assertEquals(1, disabled.path("total").asLong());
        assertEquals(Set.of(disabledPage.toString()), itemIds(disabled));
    }

    @Test
    void nonManagerNeverSeesWorkingRevisionMetadata() throws Exception {
        UUID workingVersionId = seedWorkingDraft(ownerPage, "隔离-业主通用说明（草稿）");

        Auth reader = authenticate(OWNER_ROLE_USERNAME);
        JsonNode readerList = list(reader, null);
        JsonNode readerItem = null;
        for (JsonNode item : readerList.path("items")) {
            if (ownerPage.toString().equals(item.path("id").asText())) {
                readerItem = item;
            }
        }
        assertNotNull(readerItem);
        assertTrue(readerItem.path("workingVersionId").isNull(),
                "ROLE-002 列表不得下发工作修订版 ID");
        assertTrue(readerItem.path("workingVersionStatus").isNull(),
                "ROLE-002 列表不得下发改稿状态");
        JsonNode readerDetail = readJson(detail(reader, ownerPage).andExpect(status().isOk()).andReturn());
        assertTrue(readerDetail.path("workingVersionId").isNull());
        assertTrue(readerDetail.path("workingVersionStatus").isNull());

        Auth manager = authenticate(MANAGER_USERNAME);
        JsonNode managerDetail = readJson(detail(manager, ownerPage).andExpect(status().isOk()).andReturn());
        assertEquals(workingVersionId.toString(), managerDetail.path("workingVersionId").asText());
        assertEquals("DRAFT", managerDetail.path("workingVersionStatus").asText());
    }

    // ---------- 详情可见性 ----------

    @Test
    void role002DetailHidesDraftAndUnauthorizedPages() throws Exception {
        Auth reader = authenticate(OWNER_ROLE_USERNAME);

        detail(reader, draftPage).andExpect(status().isNotFound());
        detail(reader, managerOnlyPage).andExpect(status().isNotFound());

        MvcResult visible = detail(reader, ownerPage).andExpect(status().isOk()).andReturn();
        JsonNode view = readJson(visible);
        assertEquals(ownerPage.toString(), view.path("id").asText());
        assertEquals("PUBLISHED", view.path("status").asText());
        assertEquals(1L, view.path("version").asLong());
    }

    @Test
    void managerDetailReturnsDraftPage() throws Exception {
        Auth manager = authenticate(MANAGER_USERNAME);

        MvcResult draft = detail(manager, draftPage).andExpect(status().isOk()).andReturn();
        JsonNode view = readJson(draft);
        assertEquals(draftPage.toString(), view.path("id").asText());
        assertEquals("DRAFT", view.path("status").asText());
    }

    // ---------- 制度对照可见性 ----------

    @Test
    void role002ComparisonOptionsAndCompareRespectAudience() throws Exception {
        Auth reader = authenticate(OWNER_ROLE_USERNAME);

        JsonNode options = readJson(mockMvc.perform(
                        get("/api/v1/knowledge/articles/compare-options").with(withXsrf(reader)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, options.path("total").asLong());
        Set<String> optionIds = new HashSet<>();
        options.path("items").forEach(item -> optionIds.add(item.path("id").asText()));
        assertEquals(Set.of(ownerPage.toString(), ownerRolePage.toString()), optionIds);

        // 无权来源（STAFF.allowed_roles 为 NULL）与不存在同样返回 404，且不回显标题。
        MvcResult hidden = compare(reader, ownerPage, managerOnlyPage)
                .andExpect(status().isNotFound()).andReturn();
        String hiddenPayload = hidden.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(hiddenPayload.contains("隔离-经理内部说明"), "拒绝响应不得回显隐藏来源标题");

        MvcResult compared = compare(reader, ownerPage, ownerRolePage)
                .andExpect(status().isOk()).andReturn();
        JsonNode view = readJson(compared);
        assertEquals(ownerPage.toString(), view.path("left").path("id").asText());
        assertEquals(ownerRolePage.toString(), view.path("right").path("id").asText());
    }

    // ---------- 辅助：夹具 ----------

    private void seedAccount(String username, String displayName, String role) {
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                username, displayName, hash(PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, ?)",
                UUID.randomUUID(), username, UUID.fromString(SEED_TENANT_ID), role);
    }

    /**
     * 写入一页已发布知识页：页面行先以 DRAFT 插入（I3 要求 PUBLISHED 页必须持有
     * {@code published_version_id}），再在同一语句内切到 PUBLISHED。
     */
    private UUID seedPublishedPage(String slug, String title, String audience, String allowedRole) {
        return seedPage(slug, title, "PUBLISHED", "PUBLISHED", audience, allowedRole);
    }

    /**
     * 写入一页知识页与 version_no=1 的修订版（{@code content_hash} 为 64 位十六进制）。
     *
     * @param articleStatus  页面状态 DRAFT/PUBLISHED/DISABLED
     * @param revisionStatus 修订版状态 PUBLISHED/DRAFT/SUPERSEDED
     */
    private UUID seedPage(String slug, String title, String articleStatus, String revisionStatus,
                          String audience, String allowedRole) {
        UUID tenant = UUID.fromString(SEED_TENANT_ID);
        UUID community = UUID.fromString(SEED_COMMUNITY_ID);
        UUID articleId = UUID.randomUUID();
        String content = title + "正文";
        seedJdbc.update(
                "INSERT INTO knowledge_article (id, tenant_id, community_id, slug, title, content,"
                        + " category, status, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, '隔离', 'DRAFT', 1, NOW(), NOW())",
                articleId, tenant, community, slug, title, content);
        UUID versionId = UUID.randomUUID();
        seedJdbc.update(
                "INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id,"
                        + " version_no, title, summary, aliases, category, content_md, headings_json,"
                        + " content_hash, status, source_kind)"
                        + " VALUES (?, ?, ?, ?, 1, ?, NULL, '{}', '隔离', ?, '[]'::jsonb, ?, ?, 'MANUAL')",
                versionId, tenant, community, articleId, title, content, "a".repeat(64), revisionStatus);
        seedJdbc.update(
                "INSERT INTO knowledge_article_audience (tenant_id, community_id, article_id,"
                        + " audience, allowed_roles) VALUES (?, ?, ?, ?, ?::text[])",
                tenant, community, articleId, audience,
                allowedRole == null ? null : "{" + allowedRole + "}");
        if ("PUBLISHED".equals(articleStatus)) {
            seedJdbc.update("UPDATE knowledge_article SET status = 'PUBLISHED',"
                            + " published_version_id = ?, published_at = NOW()"
                            + " WHERE tenant_id = ? AND community_id = ? AND id = ?",
                    versionId, tenant, community, articleId);
        } else {
            seedJdbc.update("UPDATE knowledge_article SET status = ?"
                            + " WHERE tenant_id = ? AND community_id = ? AND id = ?",
                    articleStatus, tenant, community, articleId);
        }
        return articleId;
    }

    private UUID seedWorkingDraft(UUID articleId, String title) {
        UUID tenant = UUID.fromString(SEED_TENANT_ID);
        UUID community = UUID.fromString(SEED_COMMUNITY_ID);
        UUID versionId = UUID.randomUUID();
        seedJdbc.update(
                "INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id,"
                        + " version_no, title, summary, aliases, category, content_md, headings_json,"
                        + " content_hash, status, source_kind)"
                        + " VALUES (?, ?, ?, ?, 2, ?, NULL, '{}', '隔离', ?, '[]'::jsonb, ?, 'DRAFT', 'MANUAL')",
                versionId, tenant, community, articleId, title, title + "草稿正文", "b".repeat(64));
        seedJdbc.update("UPDATE knowledge_article SET updated_at = NOW()"
                + " WHERE tenant_id = ? AND community_id = ? AND id = ?", tenant, community, articleId);
        return versionId;
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- 辅助：HTTP ----------

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticate(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(sessionIdFrom(result), xsrf.getValue());
    }

    private JsonNode list(Auth auth, String status) throws Exception {
        String url = "/api/v1/knowledge/articles";
        if (status != null) {
            url += "?status=" + status;
        }
        return readJson(mockMvc.perform(get(url).with(withXsrf(auth)))
                .andExpect(status().isOk()).andReturn());
    }

    private ResultActions detail(Auth auth, UUID articleId) throws Exception {
        return mockMvc.perform(get("/api/v1/knowledge/articles/" + articleId).with(withXsrf(auth)));
    }

    private ResultActions compare(Auth auth, UUID leftId, UUID rightId) throws Exception {
        // 夹具中每页 version_no=1，页面 Lock Version 同为 1。
        return mockMvc.perform(get("/api/v1/knowledge/articles/compare").with(withXsrf(auth))
                .param("leftId", leftId.toString()).param("leftVersion", "1")
                .param("rightId", rightId.toString()).param("rightVersion", "1"));
    }

    private static Set<String> itemIds(JsonNode page) {
        Set<String> ids = new HashSet<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asText()));
        return ids;
    }

    private static String sessionIdFrom(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("SESSION");
        assertNotNull(cookie, "响应必须带 SESSION cookie");
        return cookie.getValue();
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId()),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken());
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
