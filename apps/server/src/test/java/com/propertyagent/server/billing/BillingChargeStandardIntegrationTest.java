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
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.propertyagent.server.billing.repository.BillingRepository;

/**
 * 收费标准 CRUD 边界场景集成测试。
 *
 * <p>覆盖版本并发控制（If-Match 缺失/过期/正确）、角色门禁、
 * 过滤查询、以及重叠生效期等边界条件。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class BillingChargeStandardIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID UNIT = UUID.fromString("b6000000-0000-0000-0000-000000000001");
    private static final UUID PRIMARY_OWNER = UUID.fromString("b6000000-0000-0000-0000-000000000002");
    private static final String INTERNAL_PASSWORD = "Finance@2026";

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
    @MockitoSpyBean BillingRepository billingRepositorySpy;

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
        insertInternal("service", "ROLE-002");
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "1栋", "B1");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, building, "1-101", 100.00);
        insertOwner(PRIMARY_OWNER, UUID.randomUUID(), "13800001001", "主要业主");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, PRIMARY_OWNER, true);
    }

    // ── 1. PUT missing If-Match → 400 ──────────────────────────────────────

    @Test
    void updateChargeStandard_missingIfMatch_400() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode created = createStandard(finance, "物业费", "PROPERTY_FEE", "1.5");
        String id = created.get("id").asText();

        mockMvc.perform(put("/api/v1/charge-standards/" + id)
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"物业费","unitPrice":2.0,
                                 "billingPeriod":"MONTH","effectiveTo":"2026-12-31"}
                                """))
                .andExpect(status().isBadRequest());
    }

    // ── 2. PUT stale If-Match → 409 VERSION_CONFLICT ───────────────────────

    @Test
    void updateChargeStandard_staleIfMatch_409() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode created = createStandard(finance, "物业费", "PROPERTY_FEE", "1.5");
        String id = created.get("id").asText();

        mockMvc.perform(put("/api/v1/charge-standards/" + id)
                        .with(auth(finance)).header("If-Match", "999")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"物业费","unitPrice":2.0,
                                 "billingPeriod":"MONTH","effectiveTo":"2026-12-31"}
                                """))
                .andExpect(status().isConflict());
    }

    // ── 3. PUT correct If-Match → 200 ──────────────────────────────────────

    @Test
    void updateChargeStandard_correctIfMatch_200() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode created = createStandard(finance, "物业费", "PROPERTY_FEE", "1.5");
        String id = created.get("id").asText();
        String version = created.get("version").asText();

        JsonNode updated = json(mockMvc.perform(put("/api/v1/charge-standards/" + id)
                        .with(auth(finance)).header("If-Match", version)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"物业费-更新","unitPrice":2.0,
                                 "billingPeriod":"MONTH","effectiveTo":"2026-12-31"}
                                """))
                .andExpect(status().isOk()).andReturn());

        assertEquals("2", updated.get("unitPrice").asText());
        assertEquals("物业费-更新", updated.get("name").asText());
        assertEquals(String.valueOf(Long.parseLong(version) + 1), updated.get("version").asText());
    }

    // ── 4. POST disable missing If-Match → 400 ─────────────────────────────

    @Test
    void disableChargeStandard_missingIfMatch_400() throws Exception {
        Auth manager = loginInternal("manager");
        Auth finance = loginInternal("finance");
        JsonNode created = createStandard(finance, "停车费", "PARKING_FEE", "200");
        String id = created.get("id").asText();

        mockMvc.perform(post("/api/v1/charge-standards/" + id + "/disable")
                        .with(auth(manager)).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    // ── 5. POST disable stale If-Match → 409 VERSION_CONFLICT ──────────────

    @Test
    void disableChargeStandard_staleIfMatch_409() throws Exception {
        Auth manager = loginInternal("manager");
        Auth finance = loginInternal("finance");
        JsonNode created = createStandard(finance, "停车费", "PARKING_FEE", "200");
        String id = created.get("id").asText();

        mockMvc.perform(post("/api/v1/charge-standards/" + id + "/disable")
                        .with(auth(manager)).header("If-Match", "999")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict());
    }

    // ── 6. POST disable correct If-Match → 200 ─────────────────────────────

    @Test
    void disableChargeStandard_correctIfMatch_200() throws Exception {
        Auth manager = loginInternal("manager");
        Auth finance = loginInternal("finance");
        JsonNode created = createStandard(finance, "停车费", "PARKING_FEE", "200");
        String id = created.get("id").asText();
        String version = created.get("version").asText();

        JsonNode disabled = json(mockMvc.perform(post("/api/v1/charge-standards/" + id + "/disable")
                        .with(auth(manager)).header("If-Match", version)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk()).andReturn());

        assertEquals("DISABLED", disabled.get("status").asText());
    }

    // ── 7. GET list with feeType and status filters ─────────────────────────

    @Test
    void listChargeStandards_filtersByFeeTypeAndStatus() throws Exception {
        Auth finance = loginInternal("finance");
        Auth manager = loginInternal("manager");

        createStandard(finance, "物业费", "PROPERTY_FEE", "1.5");
        JsonNode parking = createStandard(finance, "停车费", "PARKING_FEE", "200");
        String parkingId = parking.get("id").asText();
        String parkingVersion = parking.get("version").asText();

        // Disable the parking standard so we have one ACTIVE + one DISABLED.
        mockMvc.perform(post("/api/v1/charge-standards/" + parkingId + "/disable")
                        .with(auth(loginInternal("manager"))).header("If-Match", parkingVersion)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        // Filter by feeType=PROPERTY_FEE → 1 result.
        JsonNode propPage = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("feeType", "PROPERTY_FEE")
                        .param("offset", "0").param("limit", "10"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, propPage.get("items").size());
        assertEquals("PROPERTY_FEE", propPage.get("items").get(0).get("feeType").asText());

        // Filter by status=DISABLED → 1 result.
        JsonNode disabledPage = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("status", "DISABLED")
                        .param("offset", "0").param("limit", "10"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, disabledPage.get("items").size());

        // Filter by feeType=PARKING_FEE + status=ACTIVE → 0 results.
        JsonNode emptyPage = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("feeType", "PARKING_FEE").param("status", "ACTIVE")
                        .param("offset", "0").param("limit", "10"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, emptyPage.get("items").size());

        // No filter → 2 results.
        JsonNode allPage = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("offset", "0").param("limit", "10"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, allPage.get("total").asInt());
    }

    @Test
    void listChargeStandards_searchesNameLiterallyAndKeepsCountAndPageConsistent() throws Exception {
        Auth finance = loginInternal("finance");
        Auth manager = loginInternal("manager");
        createStandard(finance, "水费标准", "PROPERTY_FEE", "1.5");
        createStandard(finance, "Water Fee", "PROPERTY_FEE", "2.0");
        createStandard(finance, "Rate 100%_\\Test", "PARKING_FEE", "200");
        createStandard(finance, "Rate 2", "PARKING_FEE", "250");
        String sixtyFourCharacters = "长".repeat(64);
        createStandard(finance, sixtyFourCharacters, "PROPERTY_FEE", "3.0");

        assertSearchMatches(manager, "  水费  ", 1, "水费标准");
        assertSearchMatches(manager, "wAtEr", 1, "Water Fee");
        assertSearchMatches(manager, "%", 1, "Rate 100%_\\Test");
        assertSearchMatches(manager, "_", 1, "Rate 100%_\\Test");
        assertSearchMatches(manager, "\\", 1, "Rate 100%_\\Test");
        assertSearchMatches(manager, sixtyFourCharacters, 1, sixtyFourCharacters);
        assertSearchMatches(manager, "\u3000\u00A0水费\uFEFF", 1, "水费标准");

        JsonNode combined = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", " rate ").param("feeType", "PARKING_FEE")
                        .param("status", "ACTIVE").param("offset", "0").param("limit", "1"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, combined.get("total").asInt());
        assertEquals(1, combined.get("items").size());
        assertEquals("Rate 2", combined.get("items").get(0).get("name").asText());
        JsonNode secondPage = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", "rate").param("feeType", "PARKING_FEE")
                        .param("status", "ACTIVE").param("offset", "1").param("limit", "1"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, secondPage.get("total").asInt());
        assertEquals("Rate 100%_\\Test", secondPage.get("items").get(0).get("name").asText());
        JsonNode beyond = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", "rate").param("offset", "20").param("limit", "1"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, beyond.get("total").asInt());
        assertEquals(0, beyond.get("items").size());

        JsonNode whitespace = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", "   ").param("offset", "0").param("limit", "20"))
                .andExpect(status().isOk()).andReturn());
        JsonNode omitted = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("offset", "0").param("limit", "20"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(omitted.get("total").asInt(), whitespace.get("total").asInt());
        JsonNode empty = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", "").param("offset", "0").param("limit", "20"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(omitted.get("total").asInt(), empty.get("total").asInt());
        for (String unicodeWhitespace : new String[] {"\u3000", "\u00A0"}) {
            JsonNode unicodeBlank = json(mockMvc.perform(get("/api/v1/charge-standards")
                            .with(auth(manager)).param("keyword", unicodeWhitespace)
                            .param("offset", "0").param("limit", "20"))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(omitted.get("total").asInt(), unicodeBlank.get("total").asInt());
        }
        mockMvc.perform(get("/api/v1/charge-standards").with(auth(manager))
                        .param("keyword", "x".repeat(65)))
                .andExpect(status().isBadRequest());
        JsonNode injection = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", "' OR 1=1 --"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, injection.get("total").asInt());
    }

    @Test
    void listChargeStandards_countAndPageUseOneRepeatableReadSnapshot() throws Exception {
        Auth finance = loginInternal("finance");
        Auth manager = loginInternal("manager");
        createStandard(finance, "快照标准", "PROPERTY_FEE", "1.5");
        doAnswer(invocation -> {
            long count = (long) invocation.callRealMethod();
            seed.update("INSERT INTO charge_standard(id,tenant_id,community_id,name,fee_type,unit_price,billing_period,"
                            + "effective_from,status,version,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,NOW())",
                    UUID.randomUUID(), TENANT, COMMUNITY, "并发新增", "PROPERTY_FEE", 1.0, "MONTH",
                    LocalDate.of(2026, 1, 1), "ACTIVE", 0);
            return count;
        }).when(billingRepositorySpy).countChargeStandards(any(UUID.class), any(UUID.class),
                nullable(String.class), nullable(String.class), nullable(String.class));

        JsonNode page = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("offset", "0").param("limit", "20"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, page.get("total").asInt());
        assertEquals(1, page.get("items").size());
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM charge_standard WHERE tenant_id=? AND community_id=?",
                Integer.class, TENANT, COMMUNITY));
    }

    private void assertSearchMatches(Auth manager, String keyword, int total, String expectedName) throws Exception {
        JsonNode page = json(mockMvc.perform(get("/api/v1/charge-standards")
                        .with(auth(manager)).param("keyword", keyword).param("offset", "0").param("limit", "20"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(total, page.get("total").asInt());
        assertEquals(expectedName, page.get("items").get(0).get("name").asText());
    }

    // ── 8. POST createChargeStandard role check: ROLE-002 → 403 ────────────

    @Test
    void createChargeStandard_roleCheck_serviceRole_403() throws Exception {
        Auth service = loginInternal("service");

        mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(service)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"物业费","feeType":"PROPERTY_FEE","unitPrice":1.5,
                                 "billingPeriod":"MONTH","effectiveFrom":"2026-01-01"}
                                """))
                .andExpect(status().isForbidden());
    }

    // ── 9. Overlapping effective periods → both 200 ────────────────────────

    @Test
    void createChargeStandard_overlappingEffectivePeriods_bothCreated() throws Exception {
        Auth finance = loginInternal("finance");

        JsonNode first = createStandard(finance, "物业费A", "PROPERTY_FEE", "1.5");
        assertEquals("ACTIVE", first.get("status").asText());

        JsonNode second = createStandard(finance, "物业费B", "PROPERTY_FEE", "2.0");
        assertEquals("ACTIVE", second.get("status").asText());

        assertNotNull(first.get("id").asText());
        assertNotNull(second.get("id").asText());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private JsonNode createStandard(Auth auth, String name, String feeType, String unitPrice) throws Exception {
        return json(mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(auth)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name.replace("\\", "\\\\") + "\",\"feeType\":\"" + feeType
                                + "\",\"unitPrice\":" + unitPrice
                                + ",\"billingPeriod\":\"MONTH\",\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isCreated()).andReturn());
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
                ownerId, TENANT, COMMUNITY, contactId, phone, passwordEncoder.encode(INTERNAL_PASSWORD));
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
