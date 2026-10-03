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
import com.propertyagent.server.workflow.WorkerDispatcher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 业主门户集成测试（TEST-SEC-005，Quality Spec §11 + P003-M2-4 步骤 5）。
 *
 * <p>Testcontainers + Spring Boot Test + MockMvc，真实 application_role 连接：
 * 业主登录/登出/Me（BR-002 绑定范围：仅本人房屋；存在性不泄露 401）、
 * 会话撤销（BR-005：停用/重置/改手机号）、BR-007 负向（ROLE-005 访问管理端 403、
 * 内部账号访问业主端点 403）、账号写端点生命周期（FR-ADM-006）、CSRF 豁免/防护精确断言。</p>
 *
 * <p>楼栋/房屋/联系人/绑定/账号为测试夹具，用容器超级用户直接写入
 * （FORCE RLS 下 application_role 无上下文无法直插，种子属于夹具而非业务写入）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class OwnerPortalIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    private static final String TENANT_B_ID = "dddddddd-dddd-dddd-dddd-dddddddddddd";
    private static final String COMMUNITY_B_ID = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
    private static final String BUILDING_B_ID = "ffffffff-ffff-ffff-ffff-ffffffffffff";
    private static final String UNIT_B_ID = "11111111-2222-3333-4444-555555555555";
    private static final String CONTACT_B_ID = "11111111-3333-4444-5555-666666666666";
    private static final String ACCOUNT_B_ID = "11111111-4444-5555-6666-777777777777";

    private static final String BUILDING_ID = "33333333-3333-3333-3333-333333333333";
    private static final String UNIT_1_ID = "44444444-4444-4444-4444-444444444444";
    private static final String UNIT_2_ID = "55555555-5555-5555-5555-555555555555";
    private static final String UNIT_3_ID = "66666666-6666-6666-6666-666666666666";
    private static final String CONTACT_1_ID = "77777777-7777-7777-7777-777777777777";
    private static final String CONTACT_2_ID = "88888888-8888-8888-8888-888888888888";
    private static final String CONTACT_3_ID = "99999999-9999-9999-9999-999999999999";
    private static final String CONTACT_4_ID = "abcd0001-0000-4000-8000-000000000001";
    private static final String ACCOUNT_A_ID = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String ACCOUNT_B_ID2 = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
    private static final String ACCOUNT_NO_BINDING_ID = "cccccccc-cccc-cccc-cccc-cccccccccccc";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String ADMIN_PASSWORD = "Admin@2026";
    private static final String CS_USERNAME = "seed-cs";
    private static final String CS_PASSWORD = "Cs@20268";

    private static final String OWNER_A_PHONE = "13800000001";
    private static final String OWNER_B_PHONE = "13800000002";
    private static final String OWNER_NO_BINDING_PHONE = "13800000003";
    private static final String OWNER_PASSWORD = "Owner@2026";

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
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> SEED_TENANT_ID);
        registry.add("app.seed.community-id", () -> SEED_COMMUNITY_ID);
        registry.add("app.background-dispatchers.scheduling-enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private WorkerDispatcher workerDispatcher;

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        // 业务表（FORCE RLS）：夹具由超级用户写入（与 IdentityIntegrationTest 同哲学）
        seedJdbc.update("DELETE FROM workflow_task WHERE type='owner_notification_batch'");
        seedJdbc.update("DELETE FROM owner_notification_batch_item");
        seedJdbc.update("DELETE FROM owner_notification_batch");
        seedJdbc.update("DELETE FROM property_owner_binding");
        seedJdbc.update("DELETE FROM owner_contact_unit");
        seedJdbc.update("DELETE FROM owner_account");
        seedJdbc.update("DELETE FROM owner_contact");
        seedJdbc.update("DELETE FROM property_unit");
        seedJdbc.update("DELETE FROM building");
        seedJdbc.update("DELETE FROM community WHERE id = ?", UUID.fromString(COMMUNITY_B_ID));
        seedJdbc.update("DELETE FROM tenant WHERE id = ?", UUID.fromString(TENANT_B_ID));
        seedJdbc.update("DELETE FROM role_assignment");
        seedJdbc.update("DELETE FROM internal_account");
        seedJdbc.update("DELETE FROM spring_session_attributes");
        seedJdbc.update("DELETE FROM spring_session");

        // 内部账号：ROLE-001 管理员 + ROLE-002 客服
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
                CS_USERNAME, "种子客服", hash(CS_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-002')",
                UUID.randomUUID(), CS_USERNAME, UUID.fromString(SEED_TENANT_ID));

        // Tenant A 台账夹具：楼栋 + 3 房屋 + 3 联系人 + 3 业主账号
        seedJdbc.update(
                "INSERT INTO building (id, tenant_id, community_id, name, code)"
                        + " VALUES (?, ?, ?, '1 号楼', 'B01')",
                UUID.fromString(BUILDING_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        insertUnit(UNIT_1_ID, "1-101", "89.50");
        insertUnit(UNIT_2_ID, "1-102", "95.00");
        insertUnit(UNIT_3_ID, "1-201", "102.00");
        insertContact(CONTACT_1_ID, "张三", OWNER_A_PHONE);
        insertContact(CONTACT_2_ID, "李四", OWNER_B_PHONE);
        insertContact(CONTACT_3_ID, "王五", "13800000009");
        insertContact(CONTACT_4_ID, "陈六", "13800000030");
        insertOwnerAccount(ACCOUNT_A_ID, CONTACT_1_ID, OWNER_A_PHONE, "ACTIVE");
        insertOwnerAccount(ACCOUNT_B_ID2, CONTACT_2_ID, OWNER_B_PHONE, "ACTIVE");
        insertOwnerAccount(ACCOUNT_NO_BINDING_ID, CONTACT_3_ID, OWNER_NO_BINDING_PHONE, "ACTIVE");

        // 绑定：A 业主 2 套（1 套责任人），B 业主 1 套（责任人）
        insertBinding(ACCOUNT_A_ID, UNIT_1_ID, true, LocalDate.of(2026, 1, 1));
        insertBinding(ACCOUNT_A_ID, UNIT_2_ID, false, LocalDate.of(2026, 1, 1));
        insertBinding(ACCOUNT_B_ID2, UNIT_3_ID, true, LocalDate.of(2026, 1, 1));

        // Tenant B 夹具：隔离断言（A 业主 units 不得含 B 租户房屋）
        seedJdbc.update("INSERT INTO tenant (id, name, status) VALUES (?, '租户 B', 'ACTIVE')",
                UUID.fromString(TENANT_B_ID));
        seedJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, 'B 小区', 'ACTIVE')",
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(TENANT_B_ID));
        seedJdbc.update(
                "INSERT INTO building (id, tenant_id, community_id, name, code)"
                        + " VALUES (?, ?, ?, 'B 楼', 'BB01')",
                UUID.fromString(BUILDING_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID));
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, 'B-101', 80.00, 0)",
                UUID.fromString(UNIT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(BUILDING_B_ID));
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, '赵六', '13800000020', 0)",
                UUID.fromString(CONTACT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID));
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.fromString(ACCOUNT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(CONTACT_B_ID),
                "13800000020", hash(OWNER_PASSWORD));
        seedJdbc.update(
                "INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from, version)"
                        + " VALUES (?, ?, ?, ?, ?, TRUE, ?, 0)",
                UUID.randomUUID(), UUID.fromString(TENANT_B_ID), UUID.fromString(COMMUNITY_B_ID),
                UUID.fromString(UNIT_B_ID), UUID.fromString(ACCOUNT_B_ID), LocalDate.of(2026, 1, 1));
    }

    private void insertUnit(String unitId, String name, String area) {
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 0)",
                UUID.fromString(unitId), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(BUILDING_ID),
                name, new java.math.BigDecimal(area));
    }

    private void insertContact(String contactId, String name, String phone) {
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, ?, ?, 0)",
                UUID.fromString(contactId), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), name, phone);
    }

    private void insertOwnerAccount(String accountId, String contactId, String phone, String status) {
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, ?, 0)",
                UUID.fromString(accountId), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(contactId),
                phone, hash(OWNER_PASSWORD), status);
    }

    private void insertBinding(String ownerAccountId, String unitId, boolean primaryPayer, LocalDate effectiveFrom) {
        seedJdbc.update(
                "INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from, version)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(unitId), UUID.fromString(ownerAccountId), primaryPayer, effectiveFrom);
    }

    // ---------- C09：业主站内公告 ----------

    @Test
    void notificationPreviewDeduplicatesBoundAccountsAndDoesNotWrite() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        int batchesBefore = seedJdbc.queryForObject("SELECT count(*) FROM owner_notification_batch", Integer.class);
        MvcResult result = mockMvc.perform(post("/api/v1/owner-notification-batches/preview")
                        .with(withXsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"电梯检修\",\"content\":\"本周五检修\","
                                + "\"audience\":{\"scope\":\"COMMUNITY\"}}"))
                .andExpect(status().isOk()).andReturn();

        JsonNode preview = readJson(result);
        assertEquals(2, preview.get("recipientCount").asInt(), "多套房屋的同一账号只出现一次");
        assertEquals(2, preview.get("recipients").size());
        String response = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(!response.contains(OWNER_A_PHONE) && !response.contains(OWNER_B_PHONE),
                "预览不能返回业主手机号");
        assertEquals(batchesBefore, seedJdbc.queryForObject("SELECT count(*) FROM owner_notification_batch", Integer.class),
                "预览不得写公告批次");

        Auth customerService = authenticate(CS_USERNAME, CS_PASSWORD);
        mockMvc.perform(post("/api/v1/owner-notification-batches/preview").with(withXsrf(customerService))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"电梯检修\",\"content\":\"本周五检修\","
                                + "\"audience\":{\"scope\":\"COMMUNITY\"}}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void notificationSubmissionIsAtomicAndSameIdempotencyKeyReplaysTheAcceptedBatch() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String draft = "{\"title\":\"电梯检修\",\"content\":\"本周五检修\","
                + "\"audience\":{\"scope\":\"COMMUNITY\"}}";
        JsonNode preview = readJson(mockMvc.perform(post("/api/v1/owner-notification-batches/preview")
                        .with(withXsrf(admin)).contentType(MediaType.APPLICATION_JSON).content(draft))
                .andExpect(status().isOk()).andReturn());
        String submit = "{\"title\":\"电梯检修\",\"content\":\"本周五检修\","
                + "\"audience\":{\"scope\":\"COMMUNITY\"},\"previewFingerprint\":\""
                + preview.get("previewFingerprint").asText() + "\"}";
        String key = "c09-idempotency-key-01";

        MvcResult accepted = mockMvc.perform(post("/api/v1/owner-notification-batches")
                        .with(withXsrf(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(submit))
                .andExpect(status().isAccepted()).andReturn();
        JsonNode batch = readJson(accepted);
        assertEquals("false", accepted.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals("RUNNING", batch.get("status").asText());
        assertEquals(2, batch.get("pendingCount").asInt());

        MvcResult replay = mockMvc.perform(post("/api/v1/owner-notification-batches")
                        .with(withXsrf(admin)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(submit))
                .andExpect(status().isAccepted()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(batch.get("id").asText(), readJson(replay).get("id").asText());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM owner_notification_batch", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM workflow_task WHERE type='owner_notification_batch'", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='OWNER_NOTIFICATION_BATCH_CREATED'", Integer.class));

        workerDispatcher.poll();
        MvcResult completed = mockMvc.perform(get("/api/v1/owner-notification-batches/" + batch.get("id").asText())
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode finished = readJson(completed);
        assertEquals("COMPLETED", finished.get("status").asText());
        assertEquals(2, finished.get("sentCount").asInt());
        assertEquals(0, finished.get("pendingCount").asInt());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='OWNER_NOTIFICATION_BATCH_COMPLETED'", Integer.class));

        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);
        JsonNode inbox = readJson(mockMvc.perform(get("/api/v1/owner/notices").with(withXsrf(owner)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, inbox.get("total").asInt());
        assertEquals("电梯检修", inbox.get("items").get(0).get("title").asText());
    }

    @Test
    void ownerNoticesOnlyReturnsTheAuthenticatedAccountsSentItems() throws Exception {
        UUID batchId = UUID.randomUUID();
        UUID adminId = seedJdbc.queryForObject("SELECT id FROM internal_account WHERE username=?", UUID.class,
                ADMIN_USERNAME);
        seedJdbc.update("INSERT INTO owner_notification_batch(id,tenant_id,community_id,created_by,idempotency_key,"
                        + "request_hash,scope_type,scope_ids,title,content,preview_fingerprint,status,recipient_count,accepted_at,completed_at) "
                        + "VALUES(?,?,?,?,?,repeat('a',64),'COMMUNITY','[]'::jsonb,'维修通知','请查看',repeat('b',64),'COMPLETED',2,NOW(),NOW())",
                batchId, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID), adminId,
                "seed-" + batchId);
        for (String accountId : List.of(ACCOUNT_A_ID, ACCOUNT_B_ID2)) {
            seedJdbc.update("INSERT INTO owner_notification_batch_item(id,tenant_id,community_id,batch_id,"
                            + "owner_account_id,status,processed_at) VALUES(?,?,?,?,?,'SENT',NOW())",
                    UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID), batchId,
                    UUID.fromString(accountId));
        }

        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);
        MvcResult result = mockMvc.perform(get("/api/v1/owner/notices").with(withXsrf(owner)))
                .andExpect(status().isOk()).andReturn();
        JsonNode page = readJson(result);
        assertEquals(1, page.get("total").asInt());
        assertEquals("维修通知", page.get("items").get(0).get("title").asText());
        assertTrue(!result.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(ACCOUNT_B_ID2),
                "本人收件箱不能暴露其他账号的收件项");
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- BR-002：绑定范围 ----------

    @Test
    void ownerLoginReturnsOnlyOwnBoundUnits() throws Exception {
        MvcResult result = ownerLogin(OWNER_A_PHONE, OWNER_PASSWORD);
        assertEquals(200, result.getResponse().getStatus());

        JsonNode body = readJson(result);
        assertEquals(ACCOUNT_A_ID, body.get("ownerAccountId").asText());
        assertEquals("张三", body.get("name").asText());
        assertEquals(OWNER_A_PHONE, body.get("phone").asText());
        assertEquals(2, body.get("units").size(), "A 业主仅返回本人 2 套绑定房屋（BR-002）");
        boolean hasPrimary = false;
        for (JsonNode unit : body.get("units")) {
            String unitId = unit.get("unitId").asText();
            assertTrue(unitId.equals(UNIT_1_ID) || unitId.equals(UNIT_2_ID),
                    "不得包含他人房屋（UNIT_3）或跨租户房屋（UNIT_B）");
            assertNotNull(unit.get("unitName").asText());
            if (unit.get("isPrimaryPayer").asBoolean()) {
                hasPrimary = true;
            }
        }
        assertTrue(hasPrimary, "责任人标记必须存在（BR-023）");
        assertNotNull(result.getResponse().getCookie("SESSION"), "登录必须建立 SESSION cookie");
    }

    @Test
    void ownerMeReturnsEmptyUnitsForAccountWithoutBinding() throws Exception {
        Auth owner = authenticateOwner(OWNER_NO_BINDING_PHONE, OWNER_PASSWORD);
        MvcResult me = mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isOk()).andReturn();
        assertEquals(0, readJson(me).get("units").size(), "无绑定账号 units 必须为空数组");
    }

    @Test
    void ownerAccountManagementResponsesContainOnlyTenantBoundUnits() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        JsonNode detail = readJson(mockMvc.perform(get("/api/v1/owner-accounts/" + ACCOUNT_A_ID)
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, detail.get("units").size());
        List<String> unitIds = new ArrayList<>();
        for (JsonNode binding : detail.get("units")) {
            unitIds.add(binding.get("unitId").asText());
            assertEquals(ACCOUNT_A_ID, binding.get("ownerAccountId").asText());
            assertEquals("张三", binding.get("ownerName").asText());
            assertTrue(binding.get("id").isString());
            assertTrue(binding.get("effectiveFrom").isString());
            assertTrue(binding.get("version").isString());
        }
        assertTrue(unitIds.containsAll(List.of(UNIT_1_ID, UNIT_2_ID)));
        assertTrue(!unitIds.contains(UNIT_3_ID) && !unitIds.contains(UNIT_B_ID),
                "账号详情不得包含其他业主或跨 Tenant 房屋");

        JsonNode page = readJson(mockMvc.perform(get("/api/v1/owner-accounts")
                        .with(withXsrf(admin)).param("keyword", OWNER_A_PHONE))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, page.get("total").asInt());
        assertEquals(2, page.get("items").get(0).get("units").size());

        mockMvc.perform(get("/api/v1/owner-accounts/" + ACCOUNT_B_ID).with(withXsrf(admin)))
                .andExpect(status().isNotFound());
    }

    // ---------- 存在性不泄露（TEST-SEC-005） ----------

    @Test
    void ownerLoginFailureReturnsUniformProblemDetails() throws Exception {
        seedJdbc.update("UPDATE owner_account SET status = 'DISABLED' WHERE phone = ?", OWNER_B_PHONE);

        MockHttpServletResponse missing = ownerLogin("13800000999", OWNER_PASSWORD).getResponse();
        MockHttpServletResponse wrongPassword = ownerLogin(OWNER_A_PHONE, "wrong-password").getResponse();
        MockHttpServletResponse disabled = ownerLogin(OWNER_B_PHONE, OWNER_PASSWORD).getResponse();

        for (MockHttpServletResponse response : List.of(missing, wrongPassword, disabled)) {
            assertEquals(401, response.getStatus(), "三种失败都必须 401");
            JsonNode problem = objectMapper.readTree(response.getContentAsString());
            assertEquals("urn:problem:unauthenticated", problem.get("type").asText());
            assertEquals("UNAUTHENTICATED", problem.get("code").asText());
            assertEquals("手机号或密码错误", problem.get("detail").asText());
        }
    }

    @Test
    void repeatedOwnerLoginFailuresTriggerRateLimit() throws Exception {
        // 专用手机号：不与其他用例共享失败窗口（failureWindow 是单例 bean 字段）
        String lockedPhone = "13900000999";
        // 连续 5 次错误密码 → 前 5 次均 401（统一失败文案）
        for (int i = 0; i < 5; i++) {
            assertEquals(401, ownerLogin(lockedPhone, "wrong-password").getResponse().getStatus());
        }
        // 第 6 次 → 429 RATE_LIMITED（限流期内即使密码正确也不放行）
        MockHttpServletResponse sixth = ownerLogin(lockedPhone, OWNER_PASSWORD).getResponse();
        assertEquals(429, sixth.getStatus());
        JsonNode problem = objectMapper.readTree(sixth.getContentAsString());
        assertEquals("urn:problem:rate_limited", problem.get("type").asText());
        assertEquals("RATE_LIMITED", problem.get("code").asText());
        assertEquals("登录尝试过于频繁，请稍后重试", problem.get("detail").asText());
    }

    @Test
    void ownerMeWithoutLoginReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/owner/me"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- 会话生命周期（BR-005） ----------

    @Test
    void logoutEndsOwnerSession() throws Exception {
        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);
        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/owner/logout").with(withXsrf(owner)))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfExemptForLoginButProtectedForLogout() throws Exception {
        // ownerLogin（POST）无 X-XSRF-TOKEN → 200（CSRF 豁免生效）
        MvcResult login = mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + OWNER_A_PHONE + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        String sessionId = sessionIdFrom(login);

        // ownerLogout（POST）无 X-XSRF-TOKEN → 403（CSRF 防护生效）
        mockMvc.perform(post("/api/v1/auth/owner/logout").with(sessionOnly(sessionId)))
                .andExpect(status().isForbidden());

        // ownerMe（GET）无 X-XSRF-TOKEN → 200（GET 不受 CSRF 检查）
        mockMvc.perform(get("/api/v1/auth/owner/me").with(sessionOnly(sessionId)))
                .andExpect(status().isOk());
    }

    @Test
    void disableOwnerAccountRevokesAllSessions() throws Exception {
        Auth owner = authenticateOwner(OWNER_B_PHONE, OWNER_PASSWORD);
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/disable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isUnauthorized());
        assertEquals(401, ownerLogin(OWNER_B_PHONE, OWNER_PASSWORD).getResponse().getStatus());
    }

    @Test
    void resetOwnerPasswordInvalidatesAllSessions() throws Exception {
        Auth owner = authenticateOwner(OWNER_B_PHONE, OWNER_PASSWORD);
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/reset-password")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"Reset@2026\"}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isUnauthorized());
        assertEquals(401, ownerLogin(OWNER_B_PHONE, OWNER_PASSWORD).getResponse().getStatus());
        assertEquals(200, ownerLogin(OWNER_B_PHONE, "Reset@2026").getResponse().getStatus());
    }

    @Test
    void updateOwnerAccountChangesPhoneAndRevokesOldSessions() throws Exception {
        Auth owner = authenticateOwner(OWNER_NO_BINDING_PHONE, OWNER_PASSWORD);
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String newPhone = "13800000011";
        int auditsBefore = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);

        mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + newPhone + "\"}"))
                .andExpect(status().isOk());

        assertEquals(auditsBefore + 1, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
        String auditContext = ownerAccountAuditContext(ACCOUNT_NO_BINDING_ID);
        assertTrue(auditContext.contains("phone"));
        assertTrue(!auditContext.contains(OWNER_NO_BINDING_PHONE) && !auditContext.contains(newPhone),
                "审计不得保存新旧手机号");

        // 登录标识变更：旧会话撤销（BR-005），旧手机号不能登录，新手机号可以
        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isUnauthorized());
        assertEquals(401, ownerLogin(OWNER_NO_BINDING_PHONE, OWNER_PASSWORD).getResponse().getStatus());
        assertEquals(200, ownerLogin(newPhone, OWNER_PASSWORD).getResponse().getStatus());

        // 改回他人手机号 → 409（Tenant 内唯一）
        int auditsBeforeDuplicate = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);
        mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + OWNER_A_PHONE + "\"}"))
                .andExpect(status().isConflict());
        assertEquals(auditsBeforeDuplicate, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
    }

    @Test
    void invalidPhoneReturnsBadRequestWithoutAudit() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        int auditsBefore = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);
        mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"12345\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(OWNER_NO_BINDING_PHONE, ownerAccountPhone(ACCOUNT_NO_BINDING_ID));
        assertEquals(auditsBefore, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
    }

    @Test
    void otherInternalRoleCannotEditOwnerPhone() throws Exception {
        seedJdbc.update("DELETE FROM role_assignment WHERE account_id = "
                + "(SELECT id FROM internal_account WHERE username = ?)", CS_USERNAME);
        seedJdbc.update("INSERT INTO role_assignment (id, account_id, tenant_id, role) "
                        + "VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-003')",
                UUID.randomUUID(), CS_USERNAME, UUID.fromString(SEED_TENANT_ID));
        Auth manager = authenticate(CS_USERNAME, CS_PASSWORD);
        int auditsBefore = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);
        mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(manager))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800000014\"}"))
                .andExpect(status().isForbidden());
        assertEquals(OWNER_NO_BINDING_PHONE, ownerAccountPhone(ACCOUNT_NO_BINDING_ID));
        assertEquals(auditsBefore, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
    }

    @Test
    void samePhoneUpdateDoesNotChangeSessionOrAppendAudit() throws Exception {
        Auth owner = authenticateOwner(OWNER_NO_BINDING_PHONE, OWNER_PASSWORD);
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        int auditsBefore = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);

        mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + OWNER_NO_BINDING_PHONE + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isOk());
        assertEquals(auditsBefore, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
    }

    @Test
    void role002CanEditOwnerPhone() throws Exception {
        Auth customerService = authenticate(CS_USERNAME, CS_PASSWORD);
        int auditsBefore = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);
        mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(customerService))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800000012\"}"))
                .andExpect(status().isOk());
        assertEquals(auditsBefore + 1, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
    }

    @Test
    void sessionOrAuditFailureRollsBackOwnerPhoneAndSessionDeletion() throws Exception {
        Auth owner = authenticateOwner(OWNER_NO_BINDING_PHONE, OWNER_PASSWORD);
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        int auditsBefore = ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID);
        installFailureTrigger("spring_session", "fail_owner_session_revoke", "fail_owner_session_revoke_fn",
                "DELETE", OWNER_NO_BINDING_PHONE);
        try {
            mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(admin))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800000013\"}"))
                    .andExpect(status().isInternalServerError());
            assertEquals(OWNER_NO_BINDING_PHONE, ownerAccountPhone(ACCOUNT_NO_BINDING_ID));
            assertEquals(auditsBefore, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
            mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                    .andExpect(status().isOk());
        } finally {
            dropFailureTrigger("spring_session", "fail_owner_session_revoke", "fail_owner_session_revoke_fn");
        }

        installFailureTrigger("audit_event", "fail_owner_account_audit", "fail_owner_account_audit_fn",
                "INSERT", "OWNER_ACCOUNT_UPDATED");
        try {
            mockMvc.perform(put("/api/v1/owner-accounts/" + ACCOUNT_NO_BINDING_ID).with(withXsrf(admin))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"phone\":\"13800000013\"}"))
                    .andExpect(status().isInternalServerError());
            assertEquals(OWNER_NO_BINDING_PHONE, ownerAccountPhone(ACCOUNT_NO_BINDING_ID));
            assertEquals(auditsBefore, ownerAccountAuditCount(ACCOUNT_NO_BINDING_ID));
            mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                    .andExpect(status().isOk());
        } finally {
            dropFailureTrigger("audit_event", "fail_owner_account_audit", "fail_owner_account_audit_fn");
        }
    }

    @Test
    void disableEnableOwnerAccountIsIdempotent() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/disable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/disable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/enable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/enable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        assertEquals(200, ownerLogin(OWNER_B_PHONE, OWNER_PASSWORD).getResponse().getStatus());
    }

    @Test
    void concurrentDisableBothSucceedAndFinalStatusDisabled() throws Exception {
        Auth admin1 = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        Auth admin2 = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        assertTrue(!admin1.sessionId().equals(admin2.sessionId()), "两次登录必须建立两个不同会话");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (Auth admin : List.of(admin1, admin2)) {
                results.add(pool.submit(() -> {
                    go.await();
                    return mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_A_ID + "/disable")
                                    .with(withXsrf(admin)))
                            .andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            for (Future<Integer> future : results) {
                assertEquals(204, future.get(30, TimeUnit.SECONDS), "并发 disable 必须均 204（幂等）");
            }
        } finally {
            pool.shutdownNow();
        }

        JsonNode account = readJson(mockMvc.perform(get("/api/v1/owner-accounts/" + ACCOUNT_A_ID)
                        .with(withXsrf(admin1)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("DISABLED", account.get("status").asText(), "最终状态必须 DISABLED");
    }

    // ---------- BR-007：身份隔离负向 ----------

    @Test
    void ownerCannotAccessInternalEndpoints() throws Exception {
        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);
        mockMvc.perform(get("/api/v1/auth/internal/me").with(withXsrf(owner)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/buildings").with(withXsrf(owner)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/owner-accounts").with(withXsrf(owner)))
                .andExpect(status().isForbidden());
    }

    @Test
    void internalAccountCannotAccessOwnerEndpoints() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(admin)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/auth/owner/logout").with(withXsrf(admin)))
                .andExpect(status().isForbidden());
    }

    // ---------- FR-ADM-006：账号全生命周期写端点 ----------

    @Test
    void createOwnerAccountValidatesAndCreatesLoginableAccount() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        String newPhone = "13800000010";

        // 不存在 contactId → 404
        mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + UUID.randomUUID()
                                + "\",\"phone\":\"" + newPhone + "\",\"password\":\"Owner@2026\"}"))
                .andExpect(status().isNotFound());

        // 成功 → 201（决策 8：联系人无账号才可创建）
        MvcResult created = mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + CONTACT_4_ID
                                + "\",\"phone\":\"" + newPhone + "\",\"password\":\"Owner@2026\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = readJson(created);
        assertEquals("陈六", body.get("contactName").asText());
        assertEquals("ACTIVE", body.get("status").asText());
        assertNotNull(body.get("id").asText());

        // 重复手机号 → 409
        mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + CONTACT_1_ID
                                + "\",\"phone\":\"" + newPhone + "\",\"password\":\"Owner@2026\"}"))
                .andExpect(status().isConflict());

        // 决策 8：同一联系人（已建账号）换手机号再创建 → 409 CONTACT_ACCOUNT_EXISTS
        MvcResult conflict = mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + CONTACT_3_ID
                                + "\",\"phone\":\"13800000011\",\"password\":\"Owner@2026\"}"))
                .andExpect(status().isConflict()).andReturn();
        JsonNode problem = readJson(conflict);
        assertEquals("CONTACT_ACCOUNT_EXISTS", problem.get("code").asText(),
                "联系人重复必须返回 CONTACT_ACCOUNT_EXISTS（契约 v1.0.2，区别于手机号 DUPLICATE_KEY）");

        // 新账号可直接登录
        assertEquals(200, ownerLogin(newPhone, OWNER_PASSWORD).getResponse().getStatus());
    }

    @Test
    void disabledAccountStillOccupiesContactSlot() throws Exception {
        // 决策 8（INV-015）：停用代替删除，停用账号仍占用联系人名额，不得重建；
        // 只能启用原账号。V8 唯一索引兜底并发窗口。
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        // 停用 B 业主账号（CONTACT_2_ID 持有者）
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/disable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        // 同一联系人换手机号重建 → 409 CONTACT_ACCOUNT_EXISTS（含停用）
        MvcResult disabledConflict = mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + CONTACT_2_ID
                                + "\",\"phone\":\"13800000013\",\"password\":\"Owner@2026\"}"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("CONTACT_ACCOUNT_EXISTS", readJson(disabledConflict).get("code").asText(),
                "停用账号仍占用联系人名额，必须返回 CONTACT_ACCOUNT_EXISTS");
        // 启用原账号 → 原手机号可登录（不重建）
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_B_ID2 + "/enable").with(withXsrf(admin)))
                .andExpect(status().isNoContent());
        assertEquals(200, ownerLogin(OWNER_B_PHONE, OWNER_PASSWORD).getResponse().getStatus());
    }

    @Test
    void ownerAccountWriteRoleGates() throws Exception {
        Auth cs = authenticate(CS_USERNAME, CS_PASSWORD);
        // ROLE-002 可创建账号（契约 x-roles；决策 8：换用无账号联系人）
        mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(cs))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + CONTACT_4_ID
                                + "\",\"phone\":\"13800000012\",\"password\":\"Owner@2026\"}"))
                .andExpect(status().isCreated());
        // ROLE-002 不可重置密码/停用（契约 x-roles 仅 ROLE-001）
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_A_ID + "/reset-password")
                        .with(withXsrf(cs))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"Reset@2026\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/owner-accounts/" + ACCOUNT_A_ID + "/disable").with(withXsrf(cs)))
                .andExpect(status().isForbidden());
    }

    // ---------- 辅助 ----------

    /** 已认证上下文：SESSION cookie + CSRF token（请求用 with(withXsrf(auth)) 自动携带）。 */
    private record Auth(String sessionId, String xsrfToken) {
    }

    private MvcResult ownerLogin(String phone, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
    }

    /** 业主登录并建立 Auth（SESSION + 登录响应重种的 XSRF-TOKEN cookie）。 */
    private Auth authenticateOwner(String phone, String password) throws Exception {
        MvcResult result = ownerLogin(phone, password);
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + phone);
        String sessionId = sessionIdFrom(result);
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(sessionId, xsrf.getValue());
    }

    /** 内部账号登录并建立 Auth（复用 IdentityIntegrationTest 模式）。 */
    private Auth authenticate(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + username);
        String sessionId = sessionIdFrom(result);
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(sessionId, xsrf.getValue());
    }

    private static String sessionIdFrom(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("SESSION");
        assertNotNull(cookie, "响应必须带 SESSION cookie");
        return cookie.getValue();
    }

    private static Cookie session(String sessionId) {
        return new Cookie("SESSION", sessionId);
    }

    /** 仅携带 SESSION（无 CSRF token），用于 CSRF 防护精确断言。 */
    private static RequestPostProcessor sessionOnly(String sessionId) {
        return request -> {
            request.setCookies(session(sessionId));
            return request;
        };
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

    private int ownerAccountAuditCount(String ownerAccountId) {
        return seedJdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_event WHERE action = 'OWNER_ACCOUNT_UPDATED' "
                        + "AND business_domain = 'IDENTITY' AND actor_type = 'STAFF' "
                        + "AND object_type = 'owner_account' AND result = 'SUCCESS' AND object_id = ?::uuid",
                Integer.class, ownerAccountId);
    }

    private String ownerAccountAuditContext(String ownerAccountId) {
        return seedJdbc.queryForObject(
                "SELECT context::text FROM audit_event WHERE action = 'OWNER_ACCOUNT_UPDATED' AND object_id = ?::uuid "
                        + "ORDER BY occurred_at DESC LIMIT 1",
                String.class, ownerAccountId);
    }

    private String ownerAccountPhone(String ownerAccountId) {
        return seedJdbc.queryForObject("SELECT phone FROM owner_account WHERE id = ?::uuid", String.class,
                ownerAccountId);
    }

    private void installFailureTrigger(String table, String trigger, String function, String operation,
                                       String failureValue) {
        seedJdbc.execute("CREATE FUNCTION " + function + "() RETURNS trigger AS $$ BEGIN "
                + "IF " + ("DELETE".equals(operation) ? "OLD.principal_name" : "NEW.action")
                + " = '" + failureValue + "' THEN RAISE EXCEPTION 'forced test failure'; END IF; "
                + "RETURN NEW; END; $$ LANGUAGE plpgsql");
        seedJdbc.execute("CREATE TRIGGER " + trigger + " BEFORE " + operation + " ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION " + function + "()");
    }

    private void dropFailureTrigger(String table, String trigger, String function) {
        seedJdbc.execute("DROP TRIGGER IF EXISTS " + trigger + " ON " + table);
        seedJdbc.execute("DROP FUNCTION IF EXISTS " + function + "()");
    }
}
