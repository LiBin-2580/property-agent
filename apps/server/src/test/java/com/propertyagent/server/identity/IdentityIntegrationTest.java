package com.propertyagent.server.identity;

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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import jakarta.servlet.http.Cookie;
import io.minio.MinioClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * identity 集成测试（TEST-IDN-001，Quality Spec §11）。
 *
 * <p>Testcontainers + Spring Boot Test + MockMvc，真实 application_role 连接：
 * 登录正反例（统一失败文案）、多角色并集授权（AC-002）、停用撤销会话（BR-005）、
 * 改密后其余会话失效、重置后全部会话失效（FR-ADM-001）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class IdentityIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";
    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String ADMIN_PASSWORD = "Admin@2026";

    /** Argon2 生成慢，同密码只编码一次。 */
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
        // 新容器里 application_role/migration_role 尚不存在（V1 会创建并授权），
        // Flyway 必须用容器超级用户连接（与 MigrationTest 一致）。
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

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 种子数据用容器超级用户写入（BYPASSRLS，与 MigrationTest 同哲学）；
     * internal_account/role_assignment 是 FORCE RLS，application_role 未设
     * app.tenant_id 上下文时无法直插，而种子数据属于测试夹具而非业务写入。
     */
    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedAdminAccount() {
        seedJdbc.update("DELETE FROM role_assignment");
        seedJdbc.update("DELETE FROM internal_account");
        seedJdbc.update("DELETE FROM spring_session_attributes");
        seedJdbc.update("DELETE FROM spring_session");

        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                ADMIN_USERNAME, "种子管理员", hash(ADMIN_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')",
                UUID.randomUUID(), ADMIN_USERNAME, UUID.fromString(SEED_TENANT_ID));
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- 登录正反例 ----------

    @Test
    void loginSuccessReturnsMeWithRolesAndTenantContext() throws Exception {
        MvcResult result = login(ADMIN_USERNAME, ADMIN_PASSWORD);
        assertEquals(200, result.getResponse().getStatus());

        JsonNode body = readJson(result);
        assertEquals(ADMIN_USERNAME, body.get("username").asText());
        assertEquals(SEED_TENANT_ID, body.get("tenantId").asText());
        assertEquals(SEED_COMMUNITY_ID, body.get("communityId").asText());
        assertEquals("ROLE-001", body.get("roles").get(0).asText());
        assertNotNull(body.get("communityName").asText());
        assertNotNull(result.getResponse().getCookie("SESSION"), "登录必须建立 SESSION cookie");
    }

    @Test
    void loginFailureReturnsUniformProblemDetails() throws Exception {
        // 1. 账号不存在
        MockHttpServletResponse missing = login("no-such-user", "whatever").getResponse();
        // 2. 密码错误
        MockHttpServletResponse wrongPassword = login(ADMIN_USERNAME, "wrong-password").getResponse();
        // 3. 停用账号（BR-005：停用后不能登录）
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String disabledId = createAccount(admin, "disabled-user", "Disabled@2026", List.of("ROLE-002"));
        disableAccount(admin, disabledId);
        MockHttpServletResponse disabled = login("disabled-user", "Disabled@2026").getResponse();

        for (MockHttpServletResponse response : List.of(missing, wrongPassword, disabled)) {
            assertEquals(401, response.getStatus(), "三种失败都必须 401");
            JsonNode problem = objectMapper.readTree(response.getContentAsString());
            assertEquals("urn:problem:unauthenticated", problem.get("type").asText());
            assertEquals("UNAUTHENTICATED", problem.get("code").asText());
            assertEquals("账号或密码错误", problem.get("detail").asText());
        }
    }

    @Test
    void repeatedLoginFailuresTriggerRateLimit() throws Exception {
        // 专用账号名：不与其他用例共享失败窗口（failureWindow 是单例 bean 字段）
        String lockedUser = "rate-limit-victim";
        // 连续 5 次错误密码 → 前 5 次均 401（统一失败文案）
        for (int i = 0; i < 5; i++) {
            assertEquals(401, login(lockedUser, "wrong-password").getResponse().getStatus());
        }
        // 第 6 次 → 429 RATE_LIMITED（限流期内即使密码正确也不放行）
        MockHttpServletResponse sixth = login(lockedUser, "whatever").getResponse();
        assertEquals(429, sixth.getStatus());
        JsonNode problem = objectMapper.readTree(sixth.getContentAsString());
        assertEquals("urn:problem:rate_limited", problem.get("type").asText());
        assertEquals("RATE_LIMITED", problem.get("code").asText());
        assertEquals("登录尝试过于频繁，请稍后重试", problem.get("detail").asText());
    }

    // ---------- 多角色并集授权（AC-002） ----------

    @Test
    void multiRoleAccountCanUseUnionOfAuthorizedCapabilities() throws Exception {
        // seed-admin 仅有 ROLE-001；再授予 ROLE-002 → 并集
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-002')",
                UUID.randomUUID(), ADMIN_USERNAME, UUID.fromString(SEED_TENANT_ID));

        JsonNode me = authenticateAndReadMe(ADMIN_USERNAME, ADMIN_PASSWORD);
        assertEquals(2, me.get("roles").size(), "ROLE-001+ROLE-002 并集");
        assertTrue(me.get("roles").toString().contains("ROLE-001"));
        assertTrue(me.get("roles").toString().contains("ROLE-002"));
    }

    @Test
    void accountWithoutRole001CannotAccessAdminAccounts() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        createAccount(admin, "cs-only", "Cs@20268", List.of("ROLE-002"));
        Auth csOnly = authenticate("cs-only", "Cs@20268");
        mockMvc.perform(get("/api/v1/admin/accounts").with(withXsrf(csOnly)))
                .andExpect(status().isForbidden());
    }

    @Test
    void role001CanManageAccounts() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        mockMvc.perform(get("/api/v1/admin/accounts").with(withXsrf(admin)))
                .andExpect(status().isOk());
    }

    // ---------- 停用撤销会话（BR-005） ----------

    @Test
    void disableRevokesAllSessionsAndBlocksReLogin() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String accountId = createAccount(admin, "victim", "Victim@2026", List.of("ROLE-004"));
        Auth victim = authenticate("victim", "Victim@2026");

        // 停用前旧会话可用
        mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(victim)))
                .andExpect(status().isOk());

        // 管理员停用 → 旧会话立即失效
        disableAccount(admin, accountId);
        mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(victim)))
                .andExpect(status().isUnauthorized());
        // 重新登录被拒（统一 401）
        assertEquals(401, login("victim", "Victim@2026").getResponse().getStatus());
    }

    // ---------- 改密语义 ----------

    @Test
    void changePasswordInvalidatesOtherSessionsButKeepsCurrent() throws Exception {
        createAccount(authenticate(ADMIN_USERNAME, ADMIN_PASSWORD), "changer", "Old@2026",
                List.of("ROLE-004"));
        Auth sessionA = authenticate("changer", "Old@2026");
        Auth sessionB = authenticate("changer", "Old@2026");
        assertTrue(!sessionA.sessionId.equals(sessionB.sessionId), "两次登录必须建立两个不同会话");

        mockMvc.perform(post("/api/v1/auth/internal/password").with(withXsrf(sessionA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"Old@2026\",\"newPassword\":\"New@2026\"}"))
                .andExpect(status().isNoContent());

        // 其余会话失效（BR-005），当前会话保留
        mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(sessionB)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(sessionA)))
                .andExpect(status().isOk());

        // 旧密码不能登录，新密码可以
        assertEquals(401, login("changer", "Old@2026").getResponse().getStatus());
        assertEquals(200, login("changer", "New@2026").getResponse().getStatus());
    }

    @Test
    void changePasswordWithWrongOldPasswordRejected() throws Exception {
        createAccount(authenticate(ADMIN_USERNAME, ADMIN_PASSWORD), "changer2", "Old@2026",
                List.of("ROLE-004"));
        Auth changer = authenticate("changer2", "Old@2026");

        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/password").with(withXsrf(changer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"nope\",\"newPassword\":\"New@2026\"}"))
                .andExpect(status().isBadRequest()).andReturn();
        JsonNode problem = objectMapper.readTree(result.getResponse().getContentAsString());
        assertEquals("INVALID_OLD_PASSWORD", problem.get("code").asText());
    }

    // ---------- 重置语义 ----------

    @Test
    void resetPasswordInvalidatesAllSessions() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String accountId = createAccount(admin, "reset-victim", "Old@2026", List.of("ROLE-004"));
        Auth victim = authenticate("reset-victim", "Old@2026");

        mockMvc.perform(post("/api/v1/admin/accounts/" + accountId + "/reset-password")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"Reset@2026\"}"))
                .andExpect(status().isNoContent());

        // 全部会话失效
        mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(victim)))
                .andExpect(status().isUnauthorized());
        // 旧密码不能登录，新密码可以
        assertEquals(401, login("reset-victim", "Old@2026").getResponse().getStatus());
        assertEquals(200, login("reset-victim", "Reset@2026").getResponse().getStatus());
    }

    // ---------- 辅助 ----------

    /** 已认证上下文：SESSION cookie + CSRF token（请求用 with(withXsrf(auth)) 自动携带）。 */
    private record Auth(String sessionId, String xsrfToken) {
    }

    private MvcResult login(String username, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
    }

    private JsonNode authenticateAndReadMe(String username, String password) throws Exception {
        Auth auth = authenticate(username, password);
        MvcResult me = mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(auth)))
                .andExpect(status().isOk()).andReturn();
        return readJson(me);
    }

    /** 登录并建立 Auth（SESSION + 登录响应重种的 XSRF-TOKEN cookie）。 */
    private Auth authenticate(String username, String password) throws Exception {
        MvcResult result = login(username, password);
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + username);
        String sessionId = sessionIdFrom(result);

        // csrf.spa()：认证成功后 CsrfAuthenticationStrategy 清旧 token 并重新种 cookie
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(sessionId, xsrf.getValue());
    }

    /** 创建内部账号（管理员操作），返回 accountId。 */
    private String createAccount(Auth admin, String username, String password, List<String> roles)
            throws Exception {
        String rolesJson = objectMapper.writeValueAsString(roles);
        MvcResult result = mockMvc.perform(post("/api/v1/admin/accounts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"displayName\":\"" + username
                                + "\",\"password\":\"" + password + "\",\"roles\":" + rolesJson + "}"))
                .andExpect(status().isCreated()).andReturn();
        return readJson(result).get("id").asText();
    }

    private void disableAccount(Auth admin, String accountId) throws Exception {
        mockMvc.perform(post("/api/v1/admin/accounts/" + accountId + "/disable")
                        .with(withXsrf(admin)))
                .andExpect(status().isNoContent());
    }

    private static String sessionIdFrom(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("SESSION");
        assertNotNull(cookie, "响应必须带 SESSION cookie");
        return cookie.getValue();
    }

    private static Cookie session(String sessionId) {
        return new Cookie("SESSION", sessionId);
    }

    /** RequestPostProcessor：携带 SESSION + XSRF-TOKEN cookie 与 X-XSRF-TOKEN header。 */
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