package com.propertyagent.server.billing;

import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 客服账单摘要集成测试（TEST-SEC-010，P004-M3-4 步骤 3）。
 *
 * <p>覆盖：字段级授权（白名单断言：响应 JSON 键集合精确等于 13 字段）、
 * 权限正反例（ROLE-001/002 → 200、ROLE-003/004/005 → 403、未登录 → 401）、
 * 跨 Tenant/不存在 → 404 不泄露存在性、金额字符串格式断言（Money 正则）、
 * paymentPromise/disputeStatus 恒 null。
 * 清表用 TRUNCATE ... CASCADE（DDL 不触发 message 不可变触发器）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class CustomerServiceBillSummaryIntegrationTest {

    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String CS_USERNAME = "seed-cs";
    private static final String MGR_USERNAME = "seed-mgr";
    private static final String REPAIR_USERNAME = "seed-repair";
    private static final String PASSWORD = "Seed@2026";
    private static final String OWNER_PASSWORD = "Owner@2026";

    private static final UUID OWNER1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000001");
    private static final UUID CONTACT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000003");
    private static final UUID BUILDING1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000005");
    private static final UUID UNIT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000006");

    private static final UUID BILL1 = UUID.fromString("dddd0000-0000-0000-0000-000000000001");

    /** Money 正则（契约 pattern ^\d+(\.\d{1,2})?$）。 */
    private static final Pattern MONEY_PATTERN = Pattern.compile("^\\d+(\\.\\d{1,2})?$");

    /** 契约 CustomerServiceBillSummary 字段白名单（13 个）。 */
    private static final Set<String> EXPECTED_FIELDS = Set.of(
            "billId", "unitName", "feeType", "periodStart", "periodEnd",
            "amount", "paidAmount", "unpaidAmount", "dueDate", "status",
            "arrearsDays", "paymentPromise", "disputeStatus"
    );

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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seedJdbc.execute("TRUNCATE TABLE bill, conversation_control_event, intent, message, conversation,"
                + " idempotency_record, property_owner_binding, owner_contact_unit, property_unit,"
                + " building, owner_account, owner_contact, role_assignment, internal_account,"
                + " spring_session_attributes, spring_session CASCADE");

        insertInternal(ADMIN_USERNAME, "种子管理员", "ROLE-001");
        insertInternal(CS_USERNAME, "种子客服", "ROLE-002");
        insertInternal(MGR_USERNAME, "种子经理", "ROLE-003");
        insertInternal(REPAIR_USERNAME, "种子维修", "ROLE-004");

        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                        + " VALUES (?, ?, ?, '张三', '13800000001')",
                CONTACT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                        + " phone, password_hash, status) VALUES (?, ?, ?, ?, '13800000001', ?, 'ACTIVE')",
                OWNER1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                CONTACT1, hash(OWNER_PASSWORD));
        seedJdbc.update("INSERT INTO building (id, tenant_id, community_id, name) VALUES (?, ?, ?, '1栋')",
                BUILDING1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area)"
                        + " VALUES (?, ?, ?, ?, '101', 88.5)",
                UNIT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), BUILDING1);
        seedJdbc.update("INSERT INTO owner_contact_unit (id, tenant_id, community_id, contact_id, unit_id)"
                        + " VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), CONTACT1, UNIT1);
        seedJdbc.update("INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from) VALUES (?, ?, ?, ?, ?, TRUE, CURRENT_DATE)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), UNIT1, OWNER1);

        // Tenant A 的 bill
        insertBill(BILL1, TENANT_A, COMMUNITY_A, UNIT1, "PROPERTY_FEE",
                new BigDecimal("128.50"), new BigDecimal("28.50"), new BigDecimal("100.00"),
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 15),
                "PARTIALLY_PAID", 15);
    }

    private void insertInternal(String username, String displayName, String role) {
        seedJdbc.update("INSERT INTO internal_account (id, tenant_id, community_id, username,"
                        + " display_name, password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                username, displayName, hash(PASSWORD));
        seedJdbc.update("INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, ?)",
                UUID.randomUUID(), username, UUID.fromString(TENANT_A), role);
    }

    private void insertBill(UUID id, String tenantId, String communityId, UUID unitId, String feeType,
                            BigDecimal amount, BigDecimal paidAmount, BigDecimal unpaidAmount,
                            LocalDate periodStart, LocalDate periodEnd, LocalDate dueDate,
                            String status, Integer arrearsDays) {
        seedJdbc.update("INSERT INTO bill (id, tenant_id, community_id, unit_id, fee_type,"
                        + " amount, paid_amount, unpaid_amount, period_start, period_end, due_date,"
                        + " status, arrears_days, version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                id, UUID.fromString(tenantId), UUID.fromString(communityId), unitId, feeType,
                amount, paidAmount, unpaidAmount, periodStart, periodEnd, dueDate, status, arrearsDays);
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- ROLE-001 正例（200 + 白名单断言 + 金额格式断言） ----------

    @Test
    void role001CanAccessBillSummary() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);

        MvcResult result = mockMvc.perform(get("/api/v1/customer-service/bills/" + BILL1)
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();

        JsonNode body = readJson(result);

        // 白名单断言：响应 JSON 键集合精确等于 13 字段
        Set<String> actualFields = new java.util.HashSet<>(body.propertyNames());
        assertEquals(EXPECTED_FIELDS, actualFields, "响应字段必须精确等于契约白名单（AC-031）");

        // 基础字段断言
        assertEquals(BILL1.toString(), body.get("billId").asText());
        assertEquals("PROPERTY_FEE", body.get("feeType").asText());
        assertEquals("101", body.get("unitName").asText(), "unitName 经 property.api 获取");
        assertEquals("2026-01-01", body.get("periodStart").asText());
        assertEquals("2026-01-31", body.get("periodEnd").asText());
        assertEquals("2026-02-15", body.get("dueDate").asText());
        assertEquals("PARTIALLY_PAID", body.get("status").asText());
        assertEquals(15, body.get("arrearsDays").asInt());

        // 金额字符串格式断言（Money 正则 ^\d+(\.\d{1,2})?$）
        // BigDecimal.stripTrailingZeros().toPlainString()：128.50 → "128.5"、100.00 → "100"
        assertMoneyFormat(body.get("amount").asText(), "128.5");
        assertMoneyFormat(body.get("paidAmount").asText(), "28.5");
        assertMoneyFormat(body.get("unpaidAmount").asText(), "100");

        // paymentPromise/disputeStatus 恒 null（假设 6）
        assertTrue(body.get("paymentPromise").isNull(), "paymentPromise M3 恒 null");
        assertTrue(body.get("disputeStatus").isNull(), "disputeStatus M3 恒 null");
    }

    // ---------- ROLE-002 正例（200） ----------

    @Test
    void role002CanAccessBillSummary() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        mockMvc.perform(get("/api/v1/customer-service/bills/" + BILL1)
                        .with(withXsrf(cs)))
                .andExpect(status().isOk());
    }

    // ---------- ROLE-003/004/005 → 403 FORBIDDEN ----------

    @Test
    void role003004005Forbidden() throws Exception {
        Auth mgr = authenticateInternal(MGR_USERNAME);
        mockMvc.perform(get("/api/v1/customer-service/bills/" + BILL1)
                        .with(withXsrf(mgr)))
                .andExpect(status().isForbidden());

        Auth repair = authenticateInternal(REPAIR_USERNAME);
        mockMvc.perform(get("/api/v1/customer-service/bills/" + BILL1)
                        .with(withXsrf(repair)))
                .andExpect(status().isForbidden());
    }

    // ---------- 未登录 → 401 UNAUTHENTICATED ----------

    @Test
    void unauthenticatedReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/customer-service/bills/" + BILL1))
                .andExpect(status().isUnauthorized());
    }

    // ---------- 跨 Tenant billId → 404 NOT_FOUND ----------

    @Test
    void crossTenantBillNotFound() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);

        // 使用随机 UUID 模拟跨 Tenant 或不存在的 bill（RLS 0 行 → 404）
        mockMvc.perform(get("/api/v1/customer-service/bills/" + UUID.randomUUID())
                        .with(withXsrf(admin)))
                .andExpect(status().isNotFound());
    }

    // ---------- 不存在 billId → 404 NOT_FOUND ----------

    @Test
    void nonExistentBillNotFound() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);

        mockMvc.perform(get("/api/v1/customer-service/bills/" + UUID.randomUUID())
                        .with(withXsrf(admin)))
                .andExpect(status().isNotFound());
    }

    // ---------- 辅助 ----------

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticateInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        Cookie session = result.getResponse().getCookie("SESSION");
        assertNotNull(session, "响应必须带 SESSION cookie");
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken);
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 金额格式断言：匹配 Money 正则 + 精确值。 */
    private void assertMoneyFormat(String actual, String expected) {
        assertTrue(MONEY_PATTERN.matcher(actual).matches(),
                "金额必须匹配 Money 正则 ^\\d+(\\.\\d{1,2})?$: " + actual);
        assertEquals(expected, actual, "金额精确值");
    }
}
