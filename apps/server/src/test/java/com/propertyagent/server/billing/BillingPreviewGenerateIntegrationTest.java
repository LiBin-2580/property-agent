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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Preview / generation edge-case integration tests:
 * <ul>
 *   <li>Specific unitIds filter</li>
 *   <li>Non-existent unitId 404</li>
 *   <li>DUPLICATE_BILL on re-preview after generation</li>
 *   <li>MISSING_AREA error for null-area unit</li>
 *   <li>NO_PAYER error for unit without primary payer binding</li>
 *   <li>PREVIEW_EXPIRED 409 when past expiresAt</li>
 *   <li>Concurrent generate from same preview conflict</li>
 *   <li>Idempotent replay returns same bill IDs</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class BillingPreviewGenerateIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID UNIT = UUID.fromString("b6000000-0000-0000-0000-000000000001");
    private static final UUID UNIT2 = UUID.fromString("b6000000-0000-0000-0000-000000000004");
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
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT2, TENANT, COMMUNITY, building, "1-102", 50.00);
        insertOwner(PRIMARY_OWNER, UUID.randomUUID(), "13800001001", "主要业主");
        insertOwner(SECONDARY_OWNER, UUID.randomUUID(), "13800001002", "共同业主");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, PRIMARY_OWNER, true);
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, SECONDARY_OWNER, false);
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT2, SECONDARY_OWNER, true);
    }

    // ── Test 1: Preview with specific unitIds only generates for those units ──

    @Test
    void previewWithSpecificUnitIdsOnlyGeneratesForThoseUnits() throws Exception {
        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        // Preview only for UNIT (not UNIT2)
        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31",
                                 "unitIds":["%s"]}
                                """.formatted(UNIT)))
                .andExpect(status().isOk()).andReturn());

        JsonNode items = preview.get("items");
        assertEquals(1, items.size(), "Expected exactly 1 item when filtering by single unitId");
        assertEquals(UNIT.toString(), items.get(0).get("unitId").asText());
        assertTrue(items.get(0).get("ok").asBoolean());
        assertEquals(0, preview.get("errorCount").asInt());
    }

    // ── Test 2: Non-existent unitId → 404 ───────────────────────────────────

    @Test
    void nonExistentUnitIdReturns404() throws Exception {
        Auth finance = loginInternal("finance");
        UUID nonexistent = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31",
                                 "unitIds":["%s"]}
                                """.formatted(nonexistent)))
                .andExpect(status().isNotFound());
    }

    // ── Test 3: DUPLICATE_BILL error shown on re-preview after generation ────

    @Test
    void duplicateBillErrorShownOnSecondPreview() throws Exception {
        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        // First preview — should succeed
        JsonNode preview1 = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31"}
                                """))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, preview1.get("errorCount").asInt());
        String previewId1 = preview1.get("previewId").asText();

        // Generate bills — makes them CONFIRMED_UNPAID
        mockMvc.perform(post("/api/v1/bills/generate")
                        .with(auth(finance)).header("Idempotency-Key", "dup-test-gen-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"previewId\":\"" + previewId1 + "\"}"))
                .andExpect(status().isCreated());

        // Second preview for same period + same unit — should show DUPLICATE_BILL
        JsonNode preview2 = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31",
                                 "unitIds":["%s"]}
                                """.formatted(UNIT)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, preview2.get("errorCount").asInt());
        assertEquals("DUPLICATE_BILL", preview2.get("items").get(0).get("errorCode").asText());
    }

    // ── Test 4: MISSING_AREA error for unit with zero area ───────────────────

    @Test
    void missingAreaErrorForUnitWithNullArea() throws Exception {
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "2栋", "B2");
        // Unit with area=0 (NOT NULL constraint prevents NULL; zero triggers MISSING_AREA)
        UUID noAreaUnit = UUID.randomUUID();
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                noAreaUnit, TENANT, COMMUNITY, building, "2-101", 0.00);
        // Owner binding so primaryPayerId is not null
        UUID noAreaOwner = UUID.randomUUID();
        insertOwner(noAreaOwner, UUID.randomUUID(), "13800002001", "无面积业主");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, noAreaUnit, noAreaOwner, true);

        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31",
                                 "unitIds":["%s"]}
                                """.formatted(noAreaUnit)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, preview.get("errorCount").asInt());
        assertEquals("MISSING_AREA", preview.get("items").get(0).get("errorCode").asText());
    }

    // ── Test 5: NO_PAYER error for unit without primary payer binding ────────

    @Test
    void noPayerErrorForUnitWithNoOwnerBinding() throws Exception {
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "3栋", "B3");
        // Unit with area but NO owner binding at all
        UUID noPayerUnit = UUID.randomUUID();
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                noPayerUnit, TENANT, COMMUNITY, building, "3-101", 80.00);

        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31",
                                 "unitIds":["%s"]}
                                """.formatted(noPayerUnit)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, preview.get("errorCount").asInt());
        assertEquals("NO_PAYER", preview.get("items").get(0).get("errorCode").asText());
    }

    // ── Test 6: PREVIEW_EXPIRED → 409 on generate ────────────────────────────

    @Test
    void previewExpiryCauses409() throws Exception {
        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        // Create a valid preview first
        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31"}
                                """))
                .andExpect(status().isOk()).andReturn());
        String previewId = preview.get("previewId").asText();

        // Manually backdate expires_at to the past
        seed.update("UPDATE bill_preview SET expires_at = NOW() - INTERVAL '1 hour' WHERE tenant_id=? AND id=?",
                TENANT, UUID.fromString(previewId));

        mockMvc.perform(post("/api/v1/bills/generate")
                        .with(auth(finance)).header("Idempotency-Key", "expired-preview-gen")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"previewId\":\"" + previewId + "\"}"))
                .andExpect(status().isConflict());

        // EXPIRED 状态通过 REQUIRES_NEW 独立事务持久化，不受外层回滚影响
        String status = seed.queryForObject(
                "SELECT status FROM bill_preview WHERE tenant_id=? AND id=?",
                String.class, TENANT, UUID.fromString(previewId));
        assertEquals("EXPIRED", status);
    }

    // ── Test 7: Concurrent generate from same preview — only one succeeds ─────

    @Test
    void concurrentGenerateSamePreviewGetsConflict() throws Exception {
        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        // Create preview with no errors
        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31"}
                                """))
                .andExpect(status().isOk()).andReturn());
        String previewId = preview.get("previewId").asText();
        String body = "{\"previewId\":\"" + previewId + "\"}";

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
                    MvcResult result = mockMvc.perform(post("/api/v1/bills/generate")
                                    .with(auth(finance))
                                    .header("Idempotency-Key", "concurrent-gen-" + idx)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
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
        for (CompletableFuture<Integer> f : futures) {
            int code = f.get();
            if (code == 201) successCount++;
            else if (code == 409) conflictCount++;
        }

        // 并发语义：恰好 1 个成功 + 1 个冲突，不能两个都成功也不能两个都失败
        assertEquals(1, successCount, "Exactly one generate should succeed");
        assertEquals(1, conflictCount, "Exactly one generate should get BILL_GENERATION_CONFLICT");

        // Verify: exactly 2 bills generated (1 per unit in preview), not duplicated.
        int billCount = seed.queryForObject(
                "SELECT count(*) FROM bill WHERE tenant_id=? AND status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID')",
                Integer.class, TENANT);
        assertEquals(2, billCount, "Expected exactly 2 bills (2 units in preview) but got " + billCount);
    }

    // ── Test 8: Idempotent replay returns same bill IDs ──────────────────────

    @Test
    void generateBillsIdempotentReplayReturnsSameResult() throws Exception {
        insertPropertyFeeStandard();
        Auth finance = loginInternal("finance");

        JsonNode preview = json(mockMvc.perform(post("/api/v1/bills/preview")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"feeType":"PROPERTY_FEE","periodStart":"2026-01-01","periodEnd":"2026-03-31"}
                                """))
                .andExpect(status().isOk()).andReturn());
        String previewId = preview.get("previewId").asText();
        String body = "{\"previewId\":\"" + previewId + "\"}";
        String idempotencyKey = "idempotent-replay-test";

        // First generate
        JsonNode first = json(mockMvc.perform(post("/api/v1/bills/generate")
                        .with(auth(finance)).header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn());
        String firstBillId = first.get(0).get("id").asText();
        assertEquals("CONFIRMED_UNPAID", first.get(0).get("status").asText());

        // Replay with same key + same body — must return same bill IDs
        JsonNode replay = json(mockMvc.perform(post("/api/v1/bills/generate")
                        .with(auth(finance)).header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn());
        assertEquals(firstBillId, replay.get(0).get("id").asText());

        // Exactly 2 bills in DB (not duplicated) — one per unit in preview
        assertEquals(2, seed.queryForObject(
                "SELECT count(*) FROM bill WHERE tenant_id=? AND fee_type='PROPERTY_FEE'",
                Integer.class, TENANT));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private void insertPropertyFeeStandard() {
        seed.update("""
                INSERT INTO charge_standard(id,tenant_id,community_id,name,fee_type,unit_price,billing_period,
                  effective_from,status,version,created_by,created_at,updated_by,updated_at)
                VALUES(?,?,?,'物业费','PROPERTY_FEE',1.5,'MONTH','2026-01-01','ACTIVE',0,?,NOW(),?,NOW())
                """, UUID.randomUUID(), TENANT, COMMUNITY, TENANT, TENANT);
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
