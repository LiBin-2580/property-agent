package com.propertyagent.server.billing;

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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** TEST-IDEMPOTENCY-SCOPE: 幂等键作用域隔离与边界集成测试。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class BillingIdempotencyIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID UNIT = UUID.fromString("b6000000-0000-0000-0000-000000000001");
    private static final UUID PRIMARY_OWNER = UUID.fromString("b6000000-0000-0000-0000-000000000002");
    private static final String INTERNAL_PASSWORD = "Finance@2026";
    private static final String OWNER_PASSWORD = "Owner@2026";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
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
        registry.add("app.seed.tenant-id", () -> TENANT.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY.toString());
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @MockitoBean MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE payment_adjustment,payment_allocation,payment,bill_preview,bill,charge_standard,"
                + "agent_run,conversation_control_event,intent,message,conversation,idempotency_record,"
                + "property_owner_binding,owner_contact_unit,property_unit,building,owner_account,owner_contact,"
                + "role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        insertInternal("finance", "ROLE-003");
        insertInternal("manager", "ROLE-001");
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "1栋", "B1");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, building, "1-101", 100.00);
        insertOwner(PRIMARY_OWNER, UUID.randomUUID(), "13800001001", "主要业主");
    }

    // ---- 幂等键作用域隔离 ----

    /**
     * TEST-IDEMP-SCOPE-1: 同 raw key + 不同缴费 → 409，不回放 Payment A 的结果。
     * adjustPayment 的 scopedKey = adjustPayment:hash(operatorId:rawKey)，
     * 不同 payment 产生不同 requestHash → IDEMPOTENCY_CONFLICT。
     */
    @Test
    void sameKeyDifferentPaymentMustReturn409() throws Exception {
        UUID billA = insertConfirmedBill("BILL-IDEMP-A1", "2026-01-01", "2026-01-31");
        UUID billB = insertConfirmedBill("BILL-IDEMP-A2", "2026-02-01", "2026-02-28");
        Auth finance = loginInternal("finance");

        JsonNode paymentA = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "pay-a").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billA.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String paymentIdA = paymentA.get("id").asText();

        JsonNode paymentB = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "pay-b").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billB.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String paymentIdB = paymentB.get("id").asText();

        // 首次 adjust → 成功
        mockMvc.perform(post("/api/v1/payments/" + paymentIdA + "/adjustments")
                        .with(auth(finance)).header("Idempotency-Key", "adjust-scope")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":20,\"reason\":\"scope test\"}"))
                .andExpect(status().isCreated());

        // 同 key 不同 payment → 409（scoped key 相同但 requestHash 不同）
        mockMvc.perform(post("/api/v1/payments/" + paymentIdB + "/adjustments")
                        .with(auth(finance)).header("Idempotency-Key", "adjust-scope")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":20,\"reason\":\"scope test\"}"))
                .andExpect(status().isConflict());

        // Payment B 未被调整
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM payment_adjustment WHERE payment_id=?", Integer.class,
                UUID.fromString(paymentIdB)));
    }

    /**
     * TEST-IDEMP-SCOPE-2: 同 raw key + 不同账单取消 → 409，Bill B 不被取消。
     * cancelBill 的 scopedKey = cancelBill:hash(operatorId:rawKey)，
     * 不同 billId 产生不同 requestHash → IDEMPOTENCY_CONFLICT。
     */
    @Test
    void sameKeyDifferentBillCancelMustReturn409() throws Exception {
        UUID billA = insertConfirmedBill("BILL-IDEMP-C1", "2026-01-01", "2026-01-31");
        UUID billB = insertConfirmedBill("BILL-IDEMP-C2", "2026-02-01", "2026-02-28");
        Auth finance = loginInternal("finance");

        // 取消 Bill A → 成功
        mockMvc.perform(post("/api/v1/bills/" + billA + "/cancel").with(auth(finance))
                        .header("Idempotency-Key", "cancel-scope").header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"scope test\"}"))
                .andExpect(status().isOk());

        // 同 key 取消 Bill B → 409（scoped key 相同但 requestHash 不同）
        mockMvc.perform(post("/api/v1/bills/" + billB + "/cancel").with(auth(finance))
                        .header("Idempotency-Key", "cancel-scope").header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"scope test\"}"))
                .andExpect(status().isConflict());

        // Bill B 未被取消
        assertEquals("CONFIRMED_UNPAID", seed.queryForObject(
                "SELECT status FROM bill WHERE id=?", String.class, billB));
    }

    /**
     * TEST-IDEMP-SCOPE-3: 不同 operator 同 raw key → 各自独立（operator-scoped keys）。
     * finance 的 scopedKey = operation:hash(financeAccountId:rawKey)
     * manager 的 scopedKey = operation:hash(managerAccountId:rawKey)
     * 二者不同，互不干扰。
     */
    @Test
    void differentOperatorSameKeyMustNotInterfere() throws Exception {
        UUID billA = insertConfirmedBill("BILL-IDEMP-X1", "2026-01-01", "2026-01-31");
        UUID billB = insertConfirmedBill("BILL-IDEMP-X2", "2026-02-01", "2026-02-28");

        // 需要两个都具有 ROLE-003 的用户来验证 operator-scoped key 隔离
        insertInternal("finance2", "ROLE-003");
        Auth finance = loginInternal("finance");
        Auth finance2 = loginInternal("finance2");

        // 提取 operatorId（accountId），用于计算 finance 的 scoped key
        UUID financeOperatorId = UUID.fromString(
                json(mockMvc.perform(post("/api/v1/auth/internal/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"username\":\"finance\",\"password\":\"" + INTERNAL_PASSWORD + "\"}"))
                        .andExpect(status().isOk()).andReturn()).get("accountId").asText());

        String rawKey = "cross-user-key";
        String financeScopedKey = "registerPayment:" + sha256(financeOperatorId + ":" + rawKey);

        // 预埋 finance 的 scoped key 记录（未过期 + COMPLETED → tryClaimIdempotency 无法覆盖 → 阻止 finance 的重复请求）
        seed.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at)"
                        + " VALUES(?,?,?,'COMPLETED',NOW()-INTERVAL '1 hour',NOW()+INTERVAL '1 day')",
                TENANT, financeScopedKey, "seeded");

        // finance2 同 raw key → 不同 scoped key → 不受影响
        mockMvc.perform(post("/api/v1/payments").with(auth(finance2))
                        .header("Idempotency-Key", rawKey).contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billA.toString(), "50")))
                .andExpect(status().isCreated());

        // finance 同 raw key → scoped key 已被预埋记录占用 → 409
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", rawKey).contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billB.toString(), "50")))
                .andExpect(status().isConflict());
    }

    // ---- 边界条件 ----

    /**
     * TEST-IDEMP-KEY-LEN: 65 字符 Idempotency-Key → 400 INVALID_IDEMPOTENCY_KEY。
     * requiredKey 限制为最大 64 字符。
     */
    @Test
    void keyExceeding64CharactersMustReturn400() throws Exception {
        Auth finance = loginInternal("finance");
        String longKey = "A".repeat(65);

        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", longKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(UUID.randomUUID().toString(), "100")))
                .andExpect(status().isBadRequest());
    }

    /**
     * TEST-IDEMP-EXPIRED-SCOPE: 过期 RUNNING 记录 + 正确 scoped key 格式 → 可重新 claim。
     * scopedKey 格式: operation:hash(operatorId:rawKey)
     * 过期的 RUNNING 记录应被新的 claim 覆盖。
     */
    @Test
    void expiredRunningRecordWithScopedKeyCanBeClaimedAgain() throws Exception {
        UUID billId = insertConfirmedBill("BILL-IDEMP-EXPIRED", "2026-01-01", "2026-01-31");
        Auth finance = loginInternal("finance");

        // 第一次请求：创建正常 idempotency 记录
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "expired-key").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "50")))
                .andExpect(status().isCreated());

        // 提取 operatorId 并计算正确的 scoped key
        UUID operatorId = UUID.fromString(
                json(mockMvc.perform(post("/api/v1/auth/internal/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"username\":\"finance\",\"password\":\"" + INTERNAL_PASSWORD + "\"}"))
                        .andExpect(status().isOk()).andReturn()).get("accountId").asText());
        String scopedKey = "registerPayment:" + sha256(operatorId + ":" + "expired-key");

        // 重置该记录为过期 RUNNING 状态（模拟进程中断后超时）
        seed.update("UPDATE idempotency_record SET status='RUNNING', response=NULL, "
                        + "expires_at=NOW()-INTERVAL '1 day' WHERE tenant_id=? AND key=?",
                TENANT, scopedKey);

        // 第二次请求：相同 raw key → scoped key 匹配 → 过期 RUNNING → 可重新 claim
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "expired-key").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "50")))
                .andExpect(status().isCreated());

        assertEquals("COMPLETED", seed.queryForObject(
                "SELECT status FROM idempotency_record WHERE tenant_id=? AND key=?",
                String.class, TENANT, scopedKey));
        // 过期 RUNNING 被新请求 claim → 新支付被创建（允许重新 claim 的意义）
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
    }

    // ---- helpers（与 BillingIntegrationTest 一致） ----

    private String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private void insertInternal(String username, String role) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                id, TENANT, COMMUNITY, username, username, passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), id, TENANT, role);
    }

    private void insertOwner(UUID ownerId, UUID contactId, String phone, String name) {
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contactId, TENANT, COMMUNITY, name, phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                ownerId, TENANT, COMMUNITY, contactId, phone, passwordEncoder.encode(OWNER_PASSWORD));
    }

    private UUID insertConfirmedBill(String no, String periodStart, String periodEnd) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',200,0,200,?,?,?,'CONFIRMED_UNPAID',NOW(),0)",
                id, TENANT, COMMUNITY, UNIT, no, Date.valueOf(periodStart), Date.valueOf(periodEnd), Date.valueOf(periodEnd));
        return id;
    }

    private String paymentJson(String billId, String amount) {
        return "{\"amount\":" + amount + ",\"paidAt\":\"2026-04-01T09:00:00Z\","
                + "\"method\":\"BANK_TRANSFER\",\"reference\":\"BANK-001\","
                + "\"allocations\":[{\"billId\":\"" + billId + "\",\"amount\":" + amount + "}]}";
    }

    private record Auth(String session, String xsrf) { }

    private Auth loginInternal(String username) throws Exception {
        return login("/api/v1/auth/internal/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + INTERNAL_PASSWORD + "\"}");
    }

    private Auth login(String url, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor auth(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf()); return request;
        };
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
