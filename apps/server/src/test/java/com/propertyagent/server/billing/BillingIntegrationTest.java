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
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** TEST-BILL-001~006、TEST-SM-005、TEST-SEC-009、TEST-REL-001 主链路集成测试。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class BillingIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID UNIT = UUID.fromString("b6000000-0000-0000-0000-000000000001");
    private static final UUID PRIMARY_OWNER = UUID.fromString("b6000000-0000-0000-0000-000000000002");
    private static final UUID SECONDARY_OWNER = UUID.fromString("b6000000-0000-0000-0000-000000000003");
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
        insertOwner(SECONDARY_OWNER, UUID.randomUUID(), "13800001002", "共同业主");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, PRIMARY_OWNER, true);
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, SECONDARY_OWNER, false);
    }

    @Test
    void fullBillingLifecycleAndOwnerFieldMasking() throws Exception {
        Auth finance = loginInternal("finance");
        Auth manager = loginInternal("manager");

        JsonNode standard = json(mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"物业费","feeType":"PROPERTY_FEE","unitPrice":1.5,
                                 "billingPeriod":"MONTH","effectiveFrom":"2026-01-01"}
                                """))
                .andExpect(status().isCreated()).andReturn());
        assertEquals("1.5", standard.get("unitPrice").asText());

        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31"}
                                """))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, preview.get("errorCount").asInt());
        assertEquals("450", preview.get("items").get(0).get("amount").asText());
        assertTrue(preview.get("items").get(0).get("basis").asText().contains("3月"));

        String previewId = preview.get("previewId").asText();
        JsonNode generated = json(mockMvc.perform(post("/api/v1/bills/generate")
                        .with(auth(finance)).header("Idempotency-Key", "generate-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"previewId\":\"" + previewId + "\"}"))
                .andExpect(status().isCreated()).andReturn());
        String billId = generated.get(0).get("id").asText();
        String billVersion = generated.get(0).get("version").asText();
        assertEquals("CONFIRMED_UNPAID", generated.get(0).get("status").asText());

        // 同幂等键重放不重复生成。
        JsonNode replay = json(mockMvc.perform(post("/api/v1/bills/generate")
                        .with(auth(finance)).header("Idempotency-Key", "generate-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"previewId\":\"" + previewId + "\"}"))
                .andExpect(status().isCreated()).andReturn());
        assertEquals(billId, replay.get(0).get("id").asText());

        // 经理不可登记缴费。
        mockMvc.perform(post("/api/v1/payments").with(auth(manager))
                        .header("Idempotency-Key", "forbidden").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId, "10")))
                .andExpect(status().isForbidden());

        JsonNode payment = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "payment-1").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId, "100")))
                .andExpect(status().isCreated()).andReturn());
        String paymentId = payment.get("id").asText();

        JsonNode partial = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PARTIALLY_PAID", partial.get("status").asText());
        assertEquals("100", partial.get("paidAmount").asText());

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/adjustments")
                        .with(auth(finance)).header("Idempotency-Key", "adjust-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":20,\"reason\":\"凭据金额录入错误\"}"))
                .andExpect(status().isCreated());

        JsonNode adjusted = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("80", adjusted.get("paidAmount").asText());
        assertEquals(1, adjusted.get("adjustments").size());

        JsonNode ownerDetail = json(mockMvc.perform(get("/api/v1/owner/bills/" + billId)
                        .with(auth(loginOwner("13800001001"))))
                .andExpect(status().isOk()).andReturn());
        assertTrue(ownerDetail.has("paymentMethod"));
        assertTrue(ownerDetail.has("voucherReference"));

        JsonNode secondaryDetail = json(mockMvc.perform(get("/api/v1/owner/bills/" + billId)
                        .with(auth(loginOwner("13800001002"))))
                .andExpect(status().isOk()).andReturn());
        assertFalse(secondaryDetail.has("paymentMethod"));
        assertFalse(secondaryDetail.has("voucherReference"));
        assertFalse(secondaryDetail.has("adjustmentNotes"));

        JsonNode stats = json(mockMvc.perform(get("/api/v1/billing/stats/collection-rate")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-12-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertNotNull(stats.get("confirmedAmount"));

        // 有缴费轨迹不可取消。
        mockMvc.perform(post("/api/v1/bills/" + billId + "/cancel").with(auth(finance))
                        .header("Idempotency-Key", "cancel-paid").header("If-Match", billVersion)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"测试取消\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void previewClassifiesMissingStandardWithoutCreatingDraftBill() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"feeType\":\"PARKING_FEE\",\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-03-31\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, preview.get("errorCount").asInt());
        assertEquals("MISSING_STANDARD", preview.get("items").get(0).get("errorCode").asText());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM bill", Integer.class));
    }

    @Test
    void allocationMismatchRollsBackWholePayment() throws Exception {
        UUID billId = insertConfirmedBill("BILL-TEST-000001", "2026-01-01", "2026-01-31");
        Auth finance = loginInternal("finance");
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "mismatch-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"paidAt\":\"2026-02-01T09:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":[{\"billId\":\"" + billId + "\",\"amount\":90}]}"))
                .andExpect(status().isBadRequest());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT paid_amount::int FROM bill WHERE id=?", Integer.class, billId));
    }

    @Test
    void expiredRunningIdempotencyRecordCanBeClaimedAgain() throws Exception {
        UUID billId = insertConfirmedBill("BILL-TEST-EXPIRED", "2026-01-01", "2026-01-31");
        // Compute the correct scoped key: registerPayment:SHA256(operatorId + ":" + rawKey)
        UUID financeAccountId = getInternalAccountId("finance");
        String rawKey = "expired-key";
        String scopedKey = "registerPayment:" + sha256(financeAccountId + ":" + rawKey);
        seed.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at)"
                        + " VALUES(?, ?, 'stale', 'RUNNING', NOW()-INTERVAL '2 days', NOW()-INTERVAL '1 day')",
                TENANT, scopedKey);
        Auth finance = loginInternal("finance");

        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", rawKey).contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "50")))
                .andExpect(status().isCreated());

        assertEquals("COMPLETED", seed.queryForObject(
                "SELECT status FROM idempotency_record WHERE tenant_id=? AND key=?",
                String.class, TENANT, scopedKey));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
    }

    @Test
    void cumulativeAdjustmentCannotExceedOriginalPayment() throws Exception {
        UUID billId = insertConfirmedBill("BILL-TEST-ADJUST-LIMIT", "2026-01-01", "2026-01-31");
        Auth finance = loginInternal("finance");
        JsonNode payment = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "adjust-limit-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String paymentId = payment.get("id").asText();

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/adjustments")
                        .with(auth(finance)).header("Idempotency-Key", "adjust-limit-80")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":80,\"reason\":\"首次冲销\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/adjustments")
                        .with(auth(finance)).header("Idempotency-Key", "adjust-limit-30")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":30,\"reason\":\"累计超额\"}"))
                .andExpect(status().isBadRequest());

        assertEquals(20, seed.queryForObject("SELECT paid_amount::int FROM bill WHERE id=?", Integer.class, billId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM payment_adjustment WHERE payment_id=?", Integer.class,
                UUID.fromString(paymentId)));
    }

    @Test
    void unpaidBillCanBeCancelledAndIsExcludedFromCollectionRate() throws Exception {
        UUID billId = insertConfirmedBill("BILL-TEST-000002", "2026-01-01", "2026-01-31");
        Auth finance = loginInternal("finance");
        JsonNode cancelled = json(mockMvc.perform(post("/api/v1/bills/" + billId + "/cancel")
                        .with(auth(finance)).header("Idempotency-Key", "cancel-1").header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"账单生成范围错误\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CANCELLED", cancelled.get("status").asText());

        Auth manager = loginInternal("manager");
        JsonNode stats = json(mockMvc.perform(get("/api/v1/billing/stats/collection-rate")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-12-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("0", stats.get("confirmedAmount").asText());
        assertEquals("200", stats.get("cancelledAmount").asText());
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
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',200,0,200,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)",
                id, TENANT, COMMUNITY, UNIT, no, periodStart, periodEnd, periodEnd);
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

    private Auth loginOwner(String phone) throws Exception {
        return login("/api/v1/auth/owner/login",
                "{\"phone\":\"" + phone + "\",\"password\":\"" + OWNER_PASSWORD + "\"}");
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

    private String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private UUID getInternalAccountId(String username) {
        return seed.queryForObject(
                "SELECT id FROM internal_account WHERE tenant_id=? AND username=?",
                UUID.class, TENANT, username);
    }
}
