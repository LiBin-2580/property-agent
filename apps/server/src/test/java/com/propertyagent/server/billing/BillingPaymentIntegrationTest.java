package com.propertyagent.server.billing;

import com.propertyagent.server.operations.api.AuditEventService;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Payment edge-case integration tests: multi-bill allocation, allocation
 * mismatch, duplicate billId, cancelled bill allocation, idempotent replay,
 * concurrent overpay prevention, adjustment operatorName, and original
 * payment/allocation immutability after adjustment.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class BillingPaymentIntegrationTest {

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
    @MockitoSpyBean AuditEventService auditEventService;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE audit_event,work_item,payment_promise,collection_task,"
                + "payment_adjustment,payment_allocation,payment,bill_preview,bill,charge_standard,"
                + "agent_run,conversation_control_event,intent,message,conversation,idempotency_record,"
                + "property_owner_binding,owner_contact_unit,property_unit,building,owner_account,owner_contact,"
                + "role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        insertInternal("finance", "ROLE-003");
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "1栋", "B1");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, building, "1-101", 100.00);
        insertOwner(PRIMARY_OWNER, UUID.randomUUID(), "13800001001", "主要业主");
    }

    // ── Test 1: Multi-bill allocation ──────────────────────────────────────

    @Test
    void multiBillAllocationUpdatesBothBillsCorrectly() throws Exception {
        UUID billA = insertConfirmedBill("PAY-TEST-001A", "2026-01-01", "2026-01-31");
        UUID billB = insertConfirmedBill("PAY-TEST-001B", "2026-02-01", "2026-02-28");
        Auth finance = loginInternal("finance");

        // Pay 150 total: 100 to billA, 50 to billB
        JsonNode payment = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "multi-bill-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":150,\"paidAt\":\"2026-04-01T09:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":["
                                + "{\"billId\":\"" + billA + "\",\"amount\":100},"
                                + "{\"billId\":\"" + billB + "\",\"amount\":50}]}"))
                .andExpect(status().isCreated()).andReturn());
        String paymentId = payment.get("id").asText();
        assertNotNull(paymentId);

        // Verify billA
        JsonNode detailA = json(mockMvc.perform(get("/api/v1/bills/" + billA).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("100", detailA.get("paidAmount").asText());
        assertEquals("PARTIALLY_PAID", detailA.get("status").asText());

        // Verify billB
        JsonNode detailB = json(mockMvc.perform(get("/api/v1/bills/" + billB).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("50", detailB.get("paidAmount").asText());
        assertEquals("PARTIALLY_PAID", detailB.get("status").asText());

        // Verify allocations on the payment
        JsonNode paymentDetail = json(mockMvc.perform(get("/api/v1/payments/" + paymentId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, paymentDetail.get("allocations").size());
    }

    // ── Test 2: Allocation exceeds single bill unpaid → 400 ────────────────

    @Test
    void allocationExceedsBillUnpaidReturns400() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-002", "2026-01-01", "2026-03-31");
        // Bill amount=200, unpaid=200. Try to allocate 250 to it.
        Auth finance = loginInternal("finance");
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "over-alloc-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":250,\"paidAt\":\"2026-04-01T09:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":[{\"billId\":\"" + billId + "\",\"amount\":250}]}"))
                .andExpect(status().isBadRequest());

        // Bill must remain unchanged
        assertEquals(0, seed.queryForObject("SELECT paid_amount::int FROM bill WHERE id=?", Integer.class, billId));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
    }

    // ── Test 3: Duplicate billId in allocations → 400 or rollback ──────────

    @Test
    void duplicateBillIdInAllocationsRejectedOrRolledBack() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-003", "2026-01-01", "2026-03-31");
        Auth finance = loginInternal("finance");

        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "dup-billid-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":200,\"paidAt\":\"2026-04-01T09:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":["
                                + "{\"billId\":\"" + billId + "\",\"amount\":100},"
                                + "{\"billId\":\"" + billId + "\",\"amount\":100}]}"))
                .andExpect(result -> {
                    int code = result.getResponse().getStatus();
                    assertTrue(code == 400 || code == 409 || code == 422,
                            "Expected 400/409/422 but got " + code);
                });

        // No payment created, bill unchanged
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT paid_amount::int FROM bill WHERE id=?", Integer.class, billId));
    }

    // ── Test 4: Cancelled bill cannot receive allocation ────────────────────

    @Test
    void cancelledBillInAllocationReturns400OrRollback() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-004", "2026-01-01", "2026-03-31");
        Auth finance = loginInternal("finance");

        // Cancel the bill first
        mockMvc.perform(post("/api/v1/bills/" + billId + "/cancel").with(auth(finance))
                        .header("Idempotency-Key", "cancel-bill-4").header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"测试取消\"}"))
                .andExpect(status().isOk());

        // Verify status
        JsonNode detail = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CANCELLED", detail.get("status").asText());

        // Attempt payment allocation to cancelled bill
        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "pay-cancelled-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":200,\"paidAt\":\"2026-04-01T09:00:00Z\",\"method\":\"CASH\","
                                + "\"allocations\":[{\"billId\":\"" + billId + "\",\"amount\":200}]}"))
                .andExpect(result -> {
                    int code = result.getResponse().getStatus();
                    assertTrue(code >= 400,
                            "Expected 4xx for cancelled bill allocation but got " + code);
                });

        // No payment created
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
    }

    // ── Test 5: Idempotent replay does not double deduct ───────────────────

    @Test
    void idempotentReplayDoesNotDoubleDeduct() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-005", "2026-01-01", "2026-03-31");
        Auth finance = loginInternal("finance");

        String idempotencyKey = "idempotent-replay-" + UUID.randomUUID();

        // First call
        JsonNode first = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", idempotencyKey).contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String firstPaymentId = first.get("id").asText();

        // Replay with same key
        JsonNode second = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", idempotencyKey).contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String secondPaymentId = second.get("id").asText();

        // Same payment returned
        assertEquals(firstPaymentId, secondPaymentId);

        // Bill paid_amount should be 100 (not 200)
        JsonNode bill = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("100", bill.get("paidAmount").asText());

        // Only one payment record in DB
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM payment", Integer.class));
    }

    // ── Test 6: Concurrent payments cannot overpay ──────────────────────────

    @Test
    void concurrentPaymentsCannotOverpay() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-006", "2026-01-01", "2026-03-31");
        Auth finance = loginInternal("finance");

        int threadCount = 2;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        CountDownLatch done = new CountDownLatch(threadCount);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        @SuppressWarnings("unchecked")
        CompletableFuture<Integer>[] futures = new CompletableFuture[threadCount];

        for (int i = 0; i < threadCount; i++) {
            final int idx = i;
            futures[i] = CompletableFuture.supplyAsync(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    MvcResult result = mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                                    .header("Idempotency-Key", "concurrent-" + idx)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(paymentJson(billId.toString(), "200")))
                            .andReturn();
                    return result.getResponse().getStatus();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    done.countDown();
                }
            }, executor);
        }

        assertTrue(done.await(30, TimeUnit.SECONDS));
        executor.shutdown();

        int successCount = 0;
        int conflictCount = 0;
        int otherCount = 0;
        for (CompletableFuture<Integer> f : futures) {
            int code = f.get();
            if (code == 201) successCount++;
            else if (code == 409 || code == 400) conflictCount++;
            else otherCount++;
        }

        // 并发语义：恰好一个请求成功（201），另一个被拒绝（409 STATE_CONFLICT 或 400 ALLOCATION_MISMATCH）
        assertEquals(1, successCount, "Exactly one payment should succeed");
        assertEquals(1, conflictCount, "Exactly one payment should be rejected (409 or 400)");
        assertEquals(0, otherCount, "No unexpected status codes");

        // 数据库恰好一条 Payment 记录
        int paymentCount = seed.queryForObject(
                "SELECT count(*) FROM payment WHERE tenant_id=?", Integer.class, TENANT);
        assertEquals(1, paymentCount, "Exactly one payment record in database");

        // 账单最终状态：paid_amount=200（缴清），status=PAID
        JsonNode bill = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(200, bill.get("paidAmount").asInt(), "paid_amount should be 200 (fully paid)");
        assertEquals(0, bill.get("unpaidAmount").asInt(), "unpaid_amount should be 0");
        assertEquals("PAID", bill.get("status").asText(), "bill should be PAID");
    }

    // ── Test 7: Adjustment operatorName is non-null and correct ────────────

    @Test
    void adjustmentOperatorNameIsNonNullAndCorrect() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-007", "2026-01-01", "2026-03-31");
        Auth finance = loginInternal("finance");

        JsonNode payment = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "adjust-op-1").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String paymentId = payment.get("id").asText();

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/adjustments").with(auth(finance))
                        .header("Idempotency-Key", "adjust-op-adj-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":20,\"reason\":\"测试冲销\"}"))
                .andExpect(status().isCreated());

        JsonNode billDetail = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(billDetail.has("adjustments"), "Bill detail should have adjustments array");
        assertEquals(1, billDetail.get("adjustments").size());

        JsonNode adj = billDetail.get("adjustments").get(0);
        assertNotNull(adj.get("operatorName"), "operatorName must not be null");
        assertTrue(adj.get("operatorName").asText().length() > 0, "operatorName must not be empty");
        assertEquals("finance", adj.get("operatorName").asText(),
                "operatorName should match the finance user's display_name");
    }

    // ── Test 8: Original payment/allocation unchanged after adjustment ─────

    @Test
    void originalPaymentUnchangedAfterAdjustment() throws Exception {
        UUID billId = insertConfirmedBill("PAY-TEST-008", "2026-01-01", "2026-03-31");
        Auth finance = loginInternal("finance");

        // Create payment of 100
        JsonNode payment = json(mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "orig-immutable-1").contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "100")))
                .andExpect(status().isCreated()).andReturn());
        String paymentId = payment.get("id").asText();
        assertEquals("100", payment.get("amount").asText());

        // Verify allocation
        JsonNode paymentBefore = json(mockMvc.perform(get("/api/v1/payments/" + paymentId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, paymentBefore.get("allocations").size());
        assertEquals("100", paymentBefore.get("allocations").get(0).get("amount").asText());
        assertEquals(billId.toString(), paymentBefore.get("allocations").get(0).get("billId").asText());

        // Create adjustment (REVERSAL 30)
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/adjustments").with(auth(finance))
                        .header("Idempotency-Key", "orig-immutable-adj-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"REVERSAL\",\"amount\":30,\"reason\":\"部分冲销\"}"))
                .andExpect(status().isCreated());

        // Verify payment amount unchanged
        JsonNode paymentAfter = json(mockMvc.perform(get("/api/v1/payments/" + paymentId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("100", paymentAfter.get("amount").asText(),
                "Payment amount must remain 100 after adjustment");

        // Verify allocation unchanged
        assertEquals(1, paymentAfter.get("allocations").size());
        assertEquals("100", paymentAfter.get("allocations").get(0).get("amount").asText(),
                "Allocation amount must remain 100 after adjustment");

        // Verify bill: paidAmount reflects the reversal (100 - 30 = 70)
        JsonNode billDetail = json(mockMvc.perform(get("/api/v1/bills/" + billId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("70", billDetail.get("paidAmount").asText(),
                "Bill paidAmount should reflect the adjustment");
        assertEquals(1, billDetail.get("adjustments").size());
    }

    @Test
    void publicPaymentCompletesDuePromiseWorkItemAndAuditAtomically() throws Exception {
        UUID billId = insertConfirmedBill("PAY-PROMISE-AUDIT", "2026-09-01", "2026-09-30");
        DuePromiseFixture fixture = insertDuePromiseWithWorkItem(billId);
        Auth finance = loginInternal("finance");

        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "promise-audit-" + fixture.promiseId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "200")))
                .andExpect(status().isCreated());

        assertEquals("FULFILLED", seed.queryForObject(
                "SELECT status FROM payment_promise WHERE id=?", String.class, fixture.promiseId()));
        assertEquals("DONE", seed.queryForObject(
                "SELECT status FROM work_item WHERE id=?", String.class, fixture.workItemId()));
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=? AND action='WORK_ITEM_COMPLETED'"
                        + " AND object_type='work_item' AND object_id=? AND from_state='PENDING' AND to_state='DONE'",
                Integer.class, TENANT, fixture.workItemId()));
    }

    @Test
    void publicPaymentRollsBackWhenWorkItemCompletionAuditFails() throws Exception {
        UUID billId = insertConfirmedBill("PAY-PROMISE-AUDIT-FAIL", "2026-10-01", "2026-10-31");
        DuePromiseFixture fixture = insertDuePromiseWithWorkItem(billId);
        doThrow(new IllegalStateException("forced completion audit failure"))
                .when(auditEventService).append(argThat(event ->
                        event != null && "WORK_ITEM_COMPLETED".equals(event.action())));
        Auth finance = loginInternal("finance");

        mockMvc.perform(post("/api/v1/payments").with(auth(finance))
                        .header("Idempotency-Key", "promise-audit-fail-" + fixture.promiseId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(paymentJson(billId.toString(), "200")))
                .andExpect(status().is5xxServerError());

        assertEquals("CONFIRMED_UNPAID", seed.queryForObject(
                "SELECT status FROM bill WHERE id=?", String.class, billId));
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM payment WHERE tenant_id=?", Integer.class, TENANT));
        assertEquals("DUE", seed.queryForObject(
                "SELECT status FROM payment_promise WHERE id=?", String.class, fixture.promiseId()));
        assertEquals("PENDING", seed.queryForObject(
                "SELECT status FROM work_item WHERE id=?", String.class, fixture.workItemId()));
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='WORK_ITEM_COMPLETED' AND object_id=?",
                Integer.class, fixture.workItemId()));
    }

    // ── Helpers (same patterns as BillingIntegrationTest) ───────────────────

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

    private DuePromiseFixture insertDuePromiseWithWorkItem(UUID billId) {
        UUID promiseId = UUID.randomUUID();
        UUID workItemId = UUID.randomUUID();
        String businessKey = "promise-due:" + TENANT + ":" + promiseId;
        seed.update("INSERT INTO work_item(id,tenant_id,community_id,type,status,object_id,summary,"
                        + "business_key,business_domain,version,created_at,updated_at)"
                        + " VALUES(?,?,?,'COLLECTION','PENDING',?,'到期承诺跟进',?,'COLLECTION',0,NOW(),NOW())",
                workItemId, TENANT, COMMUNITY, promiseId, businessKey);
        seed.update("INSERT INTO payment_promise(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                        + "promised_date,amount,status,follow_up_task_id,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,CURRENT_DATE-1,200,'DUE',?,1,NOW(),NOW())",
                promiseId, TENANT, COMMUNITY, billId, UNIT, PRIMARY_OWNER, workItemId);
        return new DuePromiseFixture(promiseId, workItemId);
    }

    private String paymentJson(String billId, String amount) {
        return "{\"amount\":" + amount + ",\"paidAt\":\"2026-04-01T09:00:00Z\","
                + "\"method\":\"BANK_TRANSFER\",\"reference\":\"BANK-001\","
                + "\"allocations\":[{\"billId\":\"" + billId + "\",\"amount\":" + amount + "}]}";
    }

    private record Auth(String session, String xsrf) { }

    private record DuePromiseFixture(UUID promiseId, UUID workItemId) { }

    private Auth loginInternal(String username) throws Exception {
        return login("/api/v1/auth/internal/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + INTERNAL_PASSWORD + "\"}");
    }

    private Auth login(String url, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session);
        assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor auth(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
