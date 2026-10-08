package com.propertyagent.server.property;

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
import com.propertyagent.server.property.api.PropertyLedgerImportService;
import com.propertyagent.server.property.domain.PropertyUnit;
import com.propertyagent.server.property.repository.PropertyLedgerRepository;
import io.minio.MinioClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * property 台账集成测试（TEST-SEC-004 M2 阶段口径 + 绑定语义，P003-M2-2 步骤 5）。
 *
 * <p>Testcontainers + Spring Boot Test + MockMvc，真实 application_role 连接：
 * INV-003 绑定唯一性（切换结束原责任人）、时态历史、terminateBinding 幂等（假设 11）、
 * ROLE-004 台账负向 403（BR-003，getCommunity 除外）、唯一约束 409。</p>
 *
 * <p>楼栋/房屋/联系人/业主账号为测试夹具，用容器超级用户直接写入
 * （owner_account 写接口属 M2-4，与本里程碑测试无关）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class PropertyLedgerIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    private static final String BUILDING_ID = "33333333-3333-3333-3333-333333333333";
    private static final String UNIT_A_ID = "44444444-4444-4444-4444-444444444444";
    private static final String UNIT_B_ID = "55555555-5555-5555-5555-555555555555";
    private static final String CONTACT_A_ID = "66666666-6666-6666-6666-666666666666";
    private static final String CONTACT_B_ID = "77777777-7777-7777-7777-777777777777";
    private static final String ACCOUNT_A_ID = "88888888-8888-8888-8888-888888888888";
    private static final String ACCOUNT_B_ID = "99999999-9999-9999-9999-999999999999";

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

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    /** 04.b：机制级验证 no-op UPDATE 的版本条件（FR-ADM-013/AC-052）。 */
    @Autowired
    private PropertyLedgerRepository ledgerRepository;

    /** 04.b：导入 upsert 语义验证（MANDATORY 传播，需外层事务）。 */
    @Autowired
    private PropertyLedgerImportService ledgerImportService;

    /** 04.b：为 MANDATORY 传播的导入 upsert 提供测试事务。 */
    @Autowired
    private TransactionTemplate transactionTemplate;

    /** 04.b：事务内设置 RLS 可信上下文（application_role 数据源）。 */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        // 业务表（FORCE RLS）：夹具由超级用户写入（与 IdentityIntegrationTest 同哲学）
        seedJdbc.update("DELETE FROM property_owner_binding");
        seedJdbc.update("DELETE FROM owner_contact_unit");
        seedJdbc.update("DELETE FROM owner_account");
        seedJdbc.update("DELETE FROM owner_contact");
        seedJdbc.update("DELETE FROM property_unit");
        seedJdbc.update("DELETE FROM building");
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

        // 台账夹具：楼栋 + 两房屋 + 两联系人 + 两业主账号
        seedJdbc.update(
                "INSERT INTO building (id, tenant_id, community_id, name, code)"
                        + " VALUES (?, ?, ?, '1 号楼', 'B01')",
                UUID.fromString(BUILDING_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, '1-101', 89.50, 0)",
                UUID.fromString(UNIT_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(BUILDING_ID));
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, '1-102', 95.00, 0)",
                UUID.fromString(UNIT_B_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(BUILDING_ID));
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, '张三', '13800000001', 0)",
                UUID.fromString(CONTACT_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, '李四', '13800000002', 0)",
                UUID.fromString(CONTACT_B_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.fromString(ACCOUNT_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(CONTACT_A_ID),
                "13800000001", hash("Owner@2026"));
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.fromString(ACCOUNT_B_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(CONTACT_B_ID),
                "13800000002", hash("Owner@2026"));
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- INV-003：责任人唯一与切换 ----------

    @Test
    void bindingSwitchEndsPreviousPrimaryAndKeepsHistory() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 绑定 A 为责任人
        MvcResult first = mockMvc.perform(post("/api/v1/units/" + UNIT_A_ID + "/bindings")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerAccountId\":\"" + ACCOUNT_A_ID + "\",\"isPrimaryPayer\":true}"))
                .andExpect(status().isCreated()).andReturn();
        String bindingA = readJson(first).get("id").asText();

        // 再绑定 B 为责任人：A 自动结束（INV-003 切换）
        MvcResult second = mockMvc.perform(post("/api/v1/units/" + UNIT_A_ID + "/bindings")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerAccountId\":\"" + ACCOUNT_B_ID + "\",\"isPrimaryPayer\":true}"))
                .andExpect(status().isCreated()).andReturn();
        String bindingB = readJson(second).get("id").asText();

        // 历史保留：两条绑定都在，A 已失效，B 有效且为唯一责任人
        JsonNode bindings = listBindings(admin, UNIT_A_ID);
        assertEquals(2, bindings.size(), "切换后历史必须保留");
        JsonNode a = findBinding(bindings, bindingA);
        JsonNode b = findBinding(bindings, bindingB);
        assertNotNull(a.get("effectiveTo").asText(), "原责任人必须已结束");
        assertEquals("", b.get("effectiveTo").asText(), "新责任人必须有效");
        assertTrue(b.get("isPrimaryPayer").asBoolean(), "新责任人必须为责任人");
        assertEquals("张三", a.get("ownerName").asText(), "ownerName 必须经 identity 公开服务组装");
        assertEquals("李四", b.get("ownerName").asText());
    }

    @Test
    void updateBindingCanCancelAndReassignPrimary() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String bindingA = createBinding(admin, UNIT_A_ID, ACCOUNT_A_ID, true);
        createBinding(admin, UNIT_A_ID, ACCOUNT_B_ID, false);

        // 取消 A 的责任人
        mockMvc.perform(put("/api/v1/bindings/" + bindingA)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isPrimaryPayer\":false}"))
                .andExpect(status().isOk());

        JsonNode afterCancel = listBindings(admin, UNIT_A_ID);
        assertEquals(2, afterCancel.size());
        for (JsonNode b : afterCancel) {
            assertTrue(!b.get("isPrimaryPayer").asBoolean(), "取消后无有效责任人");
        }

        // 重新指定 B
        String bindingB = afterCancel.get(0).get("id").asText().equals(bindingA)
                ? afterCancel.get(1).get("id").asText() : afterCancel.get(0).get("id").asText();
        mockMvc.perform(put("/api/v1/bindings/" + bindingB)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isPrimaryPayer\":true}"))
                .andExpect(status().isOk());
        JsonNode afterReassign = listBindings(admin, UNIT_A_ID);
        long primaries = 0;
        for (JsonNode b : afterReassign) {
            if (b.get("isPrimaryPayer").asBoolean()) {
                primaries++;
            }
        }
        assertEquals(1, primaries, "任一时刻最多一个有效责任人");
        assertTrue(!findBinding(afterReassign, bindingA).get("isPrimaryPayer").asBoolean(),
                "A 保持非责任人");
    }

    @Test
    void terminateBindingIsIdempotentAndRemovesPrimary() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String bindingId = createBinding(admin, UNIT_A_ID, ACCOUNT_A_ID, true);
        // effectiveFrom 为创建当天（LocalDate.now()），日期用相对值避免"日期炸弹"：
        // 写死 2026-08-16 在 2026-08-17 之后运行必 400（CI 复现：terminate 校验
        // effectiveTo 不得早于 effectiveFrom）
        LocalDate today = LocalDate.now();

        // 终止：200 + 返回当前 BindingResponse
        mockMvc.perform(post("/api/v1/bindings/" + bindingId + "/terminate")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveTo\":\"" + today + "\",\"reason\":\"搬离\"}"))
                .andExpect(status().isOk());

        // 重复终止：幂等 200（假设 11）
        mockMvc.perform(post("/api/v1/bindings/" + bindingId + "/terminate")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveTo\":\"" + today.plusDays(1) + "\"}"))
                .andExpect(status().isOk());

        JsonNode bindings = listBindings(admin, UNIT_A_ID);
        assertEquals(1, bindings.size());
        assertEquals(today.toString(), findBinding(bindings, bindingId).get("effectiveTo").asText(),
                "幂等重复终止不得覆盖首次终止日期");
    }

    @Test
    void createBindingWithFutureInvalidTerminateRejected() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String bindingId = createBinding(admin, UNIT_A_ID, ACCOUNT_A_ID, false);
        mockMvc.perform(post("/api/v1/bindings/" + bindingId + "/terminate")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveTo\":\"2020-01-01\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---------- TEST-SEC-004 M2 阶段：ROLE-004 台账负向（假设 5） ----------

    @Test
    void role004CanReadCommunityButNotLedger() throws Exception {
        Auth repair = authenticate(REPAIR_USERNAME, REPAIR_PASSWORD);
        mockMvc.perform(get("/api/v1/community").with(withXsrf(repair)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/buildings").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/units").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/owner-contacts").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/units/" + UNIT_A_ID + "/bindings").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/units").with(withXsrf(repair))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buildingId\":\"" + BUILDING_ID + "\",\"name\":\"1-103\",\"area\":80}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/owner-accounts").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
    }

    // ---------- 唯一约束 409 ----------

    @Test
    void duplicateUnitNameAndContactPhoneReturn409() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 房屋编号 Community 内唯一
        mockMvc.perform(post("/api/v1/units").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buildingId\":\"" + BUILDING_ID + "\",\"name\":\"1-101\",\"area\":80}"))
                .andExpect(status().isConflict());

        // 联系人手机号 Tenant 内唯一
        mockMvc.perform(post("/api/v1/owner-contacts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"王五\",\"phone\":\"13800000001\"}"))
                .andExpect(status().isConflict());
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

    private String createBinding(Auth admin, String unitId, String accountId, boolean primary)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/units/" + unitId + "/bindings")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerAccountId\":\"" + accountId
                                + "\",\"isPrimaryPayer\":" + primary + "}"))
                .andExpect(status().isCreated()).andReturn();
        return readJson(result).get("id").asText();
    }

    private JsonNode listBindings(Auth admin, String unitId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/units/" + unitId + "/bindings")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private JsonNode findBinding(JsonNode bindings, String bindingId) {
        for (JsonNode b : bindings) {
            if (b.get("id").asText().equals(bindingId)) {
                return b;
            }
        }
        throw new AssertionError("绑定不存在: " + bindingId);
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

    // ---------- 04.b：台账最近编辑时间（FR-ADM-013/AC-052，TEST-PROP-001） ----------

    @Test
    void getCommunityLastEditTracksLedgerChanges() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        Instant initial = lastEditAt(admin);
        assertNotNull(initial, "种子台账必然存在 updatedAt 最大值");

        // 手工新增楼栋计入编辑：时间前进到创建时刻
        mockMvc.perform(post("/api/v1/buildings")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"04B 楼\",\"code\":\"B04B\"}"))
                .andExpect(status().isCreated());
        Instant afterCreate = lastEditAt(admin);
        assertTrue(afterCreate.isAfter(initial), "新增楼栋后最近编辑时间必须前进");

        // 手工实际修改房屋面积计入编辑：时间前进到该次实际字段更新写入时刻
        mockMvc.perform(put("/api/v1/units/" + UNIT_A_ID)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"1-101\",\"area\":99.99}"))
                .andExpect(status().isOk());
        assertTrue(lastEditAt(admin).isAfter(afterCreate), "实际修改房屋后最近编辑时间必须前进");
    }

    @Test
    void manualNoOpDoesNotRefreshLastEdit() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 基准：一次实际修改锁定当前最近编辑时间
        mockMvc.perform(put("/api/v1/units/" + UNIT_A_ID)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"1-101\",\"area\":88.88}"))
                .andExpect(status().isOk());
        Instant baseline = lastEditAt(admin);

        // 房屋同值提交：200 且时间不变
        mockMvc.perform(put("/api/v1/units/" + UNIT_A_ID)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"1-101\",\"area\":88.88}"))
                .andExpect(status().isOk());
        assertEquals(baseline, lastEditAt(admin), "房屋同值提交不得刷新最近编辑时间");

        // 楼栋同值提交：时间不变
        mockMvc.perform(put("/api/v1/buildings/" + BUILDING_ID)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"1 号楼\",\"code\":\"B01\"}"))
                .andExpect(status().isOk());
        assertEquals(baseline, lastEditAt(admin), "楼栋同值提交不得刷新最近编辑时间");

        // 小区同值提交（种子名“演示小区”、address NULL）：时间不变
        mockMvc.perform(put("/api/v1/community")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"演示小区\"}"))
                .andExpect(status().isOk());
        assertEquals(baseline, lastEditAt(admin), "小区同值提交不得刷新最近编辑时间");
    }

    @Test
    void unitNoOpSuccessKeepsVersionAndTimeSemantics() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        UUID unitId = UUID.fromString(UNIT_A_ID);
        Instant updatedAtBefore = seedJdbc.queryForObject(
                "SELECT updated_at FROM property_unit WHERE id = ?", Instant.class, unitId);
        long versionBefore = seedJdbc.queryForObject(
                "SELECT version FROM property_unit WHERE id = ?", Long.class, unitId);

        // no-op 成功：仍执行带读取版本条件的 UPDATE → version 递增、updated_at 不变
        MvcResult result = mockMvc.perform(put("/api/v1/units/" + UNIT_A_ID)
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"1-101\",\"area\":89.50}"))
                .andExpect(status().isOk()).andReturn();
        long versionAfter = seedJdbc.queryForObject(
                "SELECT version FROM property_unit WHERE id = ?", Long.class, unitId);
        Instant updatedAtAfter = seedJdbc.queryForObject(
                "SELECT updated_at FROM property_unit WHERE id = ?", Instant.class, unitId);
        assertEquals(versionBefore + 1, versionAfter, "no-op 成功必须按现有机制递增版本");
        assertEquals(updatedAtBefore, updatedAtAfter, "no-op 成功不得刷新房屋 updated_at");
        // 响应必须携带库内新版本，不得回传滞后版本（04.b Review 修正项）
        assertEquals(String.valueOf(versionAfter),
                readJson(result).get("version").asText(), "no-op 响应 version 必须与数据库新版本一致");
    }

    @Test
    void ledgerUnitUpdateKeepsVersionConditionForConcurrency() throws Exception {
        // 并发确定性验证（READ COMMITTED，与应用事务一致）：事务内读取版本后，
        // 另一连接先提交实际修改；事务内以过期版本条件 UPDATE 必须影响 0 行——
        // 该 0 行来自版本条件不匹配而非 RLS 拒绝（GUC 已在本事务内设置，行可见）。
        // 应用层把 updateUnit 返回 0 转为 409 VERSION_CONFLICT 的分支由服务层测试覆盖。
        UUID unitId = UUID.fromString(UNIT_A_ID);
        UUID tenantId = UUID.fromString(SEED_TENANT_ID);
        UUID communityId = UUID.fromString(SEED_COMMUNITY_ID);
        transactionTemplate.executeWithoutResult(tx -> {
            jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
            jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
            PropertyUnit current = ledgerRepository.findUnitById(tenantId, unitId).orElseThrow();
            PropertyUnit stale = new PropertyUnit();
            stale.setId(unitId);
            stale.setVersion(current.getVersion());
            // 并发连接（超级用户）在读取之后、提交之前实际修改并推进版本
            seedJdbc.update("UPDATE property_unit SET version = version + 1 WHERE id = ?", unitId);
            assertEquals(0, ledgerRepository.updateUnit(stale), "过期版本 UPDATE 必须影响 0 行（并发检测保留）");
        });
    }

    @Test
    void lastEditFallsBackToCommunityWhenNoBuildingsOrUnits() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        seedJdbc.update("DELETE FROM property_owner_binding");
        seedJdbc.update("DELETE FROM owner_contact_unit");
        seedJdbc.update("DELETE FROM property_unit");
        seedJdbc.update("DELETE FROM building");
        Instant communityUpdatedAt = seedJdbc.queryForObject(
                "SELECT updated_at FROM community WHERE tenant_id = ?",
                Instant.class, UUID.fromString(SEED_TENANT_ID));
        assertEquals(communityUpdatedAt, lastEditAt(admin),
                "仅社区记录存在时必须返回 community.updated_at");
    }

    @Test
    void importUpsertRefreshesLastEditOnlyOnActualChange() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        UUID tenantId = UUID.fromString(SEED_TENANT_ID);
        UUID communityId = UUID.fromString(SEED_COMMUNITY_ID);
        UUID operatorId = UUID.randomUUID();

        // 直接调用导入写入口需在事务内先设置 RLS 可信上下文（与 ToolPipeline/Billing 同机制）
        Runnable activateRls = () -> {
            jdbcTemplate.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
            jdbcTemplate.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
        };

        // 重复导入完全相同内容：不刷新时间（既有 upsert 语义，FR-ADM-013 口径）
        Instant baseline = lastEditAt(admin);
        transactionTemplate.executeWithoutResult(tx -> {
            activateRls.run();
            ledgerImportService.upsertUnit(
                    tenantId, communityId, UUID.fromString(BUILDING_ID), "1-101",
                    new BigDecimal("89.50"), null, operatorId);
        });
        assertEquals(baseline, lastEditAt(admin), "导入无实际变化不得刷新最近编辑时间");

        // 导入实际更新面积：时间前进
        transactionTemplate.executeWithoutResult(tx -> {
            activateRls.run();
            ledgerImportService.upsertUnit(
                    tenantId, communityId, UUID.fromString(BUILDING_ID), "1-101",
                    new BigDecimal("91.20"), null, operatorId);
        });
        assertTrue(lastEditAt(admin).isAfter(baseline), "导入实际更新必须刷新最近编辑时间");

        // 导入新增楼栋：时间前进
        Instant beforeImportCreate = lastEditAt(admin);
        transactionTemplate.executeWithoutResult(tx -> {
            activateRls.run();
            ledgerImportService.upsertBuildingByName(
                    tenantId, communityId, "导入楼栋", "IMP01", operatorId);
        });
        assertTrue(lastEditAt(admin).isAfter(beforeImportCreate), "导入新增必须刷新最近编辑时间");
    }

    private Instant lastEditAt(Auth admin) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/community/last-edit").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return Instant.parse(readJson(result).get("lastEditedAt").asText());
    }
}