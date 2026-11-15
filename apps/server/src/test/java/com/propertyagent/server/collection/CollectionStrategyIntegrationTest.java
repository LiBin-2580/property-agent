package com.propertyagent.server.collection;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.application.CollectionDailyScanServiceImpl;
import com.propertyagent.server.collection.application.CollectionNotificationAdapter;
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

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 15.c/29 催缴策略集成测试（TEST-COL-29，真实 PostgreSQL）。
 *
 * <p>覆盖 SYSTEM_DEFAULT/CUSTOM 来源、全量节点校验、乐观锁、审计事件，
 * 以及停用节点在每日扫描中不触达、不推进任务阶段（恢复启用后按既有防重处理）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class CollectionStrategyIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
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
    @Autowired CollectionDailyScanServiceImpl dailyScanService;
    @MockitoBean MinioClient minioClient;
    @MockitoBean CollectionNotificationAdapter notificationAdapter;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private UUID billId;
    private UUID unitId;
    private UUID financeId;

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE collection_strategy, audit_event, collection_reminder, collection_task,"
                + "bill, idempotency_record, property_owner_binding, owner_contact_unit, property_unit,"
                + "building, owner_account, owner_contact, role_assignment, internal_account,"
                + "spring_session_attributes, spring_session CASCADE");
        financeId = insertInternal("a-finance", "ROLE-003");
        insertInternal("a-manager", "ROLE-001");
        insertInternal("a-service", "ROLE-002");
        seedBillOverdueOneDay();
    }

    private void seedBillOverdueOneDay() {
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "1栋", "B1");
        unitId = UUID.randomUUID();
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                unitId, TENANT, COMMUNITY, building, "1-101", 100.00);
        UUID ownerContact = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                ownerContact, TENANT, COMMUNITY, "业主", "13800001001");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?,'ACTIVE',0)",
                owner, TENANT, COMMUNITY, ownerContact, "13800001001", passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, unitId, owner, true);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        billId = UUID.randomUUID();
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',600.00,0.00,600.00,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)",
                billId, TENANT, COMMUNITY, unitId, "BILL-STRAT-001",
                today.minusMonths(1).withDayOfMonth(1).toString(),
                today.minusMonths(1).withDayOfMonth(28).toString(),
                today.minusDays(1).toString());
    }

    private CollectionBillingQueryService.BillInfo overdueBillInfo() {
        LocalDate dueDate = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(1);
        UUID ownerId = seed.queryForObject(
                "SELECT owner_account_id FROM property_owner_binding WHERE unit_id=?::uuid AND is_primary_payer",
                UUID.class, unitId.toString());
        return new CollectionBillingQueryService.BillInfo(billId, unitId, ownerId, "PROPERTY_FEE",
                BigDecimal.valueOf(600), dueDate, "CONFIRMED_UNPAID", "BILL-STRAT-001");
    }



    // ── 1. 无配置行 → SYSTEM_DEFAULT 全启用 ─────────────────────────────────

    @Test
    void getWithoutRow_returnsSystemDefault_allEnabled() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode strategy = json(mockMvc.perform(get("/api/v1/collection-strategy").with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("SYSTEM_DEFAULT", strategy.get("source").asText());
        assertEquals("0", strategy.get("version").asText());
        for (String stage : new String[] {"1", "7", "15", "30"}) {
            assertTrue(strategy.get("nodes").get(stage).get("enabled").asBoolean(), "stage " + stage);
            assertEquals("OWNER_WEB", strategy.get("nodes").get(stage).get("channel").asText());
        }
    }

    // ── 2. PUT 创建 CUSTOM 配置 + 审计；版本推进；再次读取一致 ────────────────

    @Test
    void update_createsCustomRow_withAudit_thenConflictOnStaleVersion() throws Exception {
        Auth finance = loginInternal("a-finance");
        String body = nodesJson(false, true, true, true);

        JsonNode updated = json(mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CUSTOM", updated.get("source").asText());
        assertEquals("1", updated.get("version").asText());
        assertEquals(false, updated.get("nodes").get("1").get("enabled").asBoolean());
        assertNotNull(updated.get("updatedAt").asText());
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='COLLECTION_STRATEGY_UPDATED'", Integer.class));

        // 旧版本再次提交 → 409
        mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());

        // 正确版本再次提交 → version 2
        JsonNode second = json(mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", updated.get("version").asText())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn());
        assertEquals("2", second.get("version").asText());
        assertEquals(2, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='COLLECTION_STRATEGY_UPDATED'", Integer.class));
    }

    // ── 3. 缺节点键/非法渠道 → 400 ─────────────────────────────────────────

    @Test
    void update_rejectsMissingStageAndInvalidChannel() throws Exception {
        Auth finance = loginInternal("a-finance");
        String missing = "{\"nodes\":{\"1\":{\"enabled\":true,\"channel\":\"OWNER_WEB\"},"
                + "\"7\":{\"enabled\":true,\"channel\":\"OWNER_WEB\"},"
                + "\"15\":{\"enabled\":true,\"channel\":\"OWNER_WEB\"}}}";
        mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(missing))
                .andExpect(status().isBadRequest());
        String badChannel = "{\"nodes\":{\"1\":{\"enabled\":true,\"channel\":\"SMS\"},"
                + "\"7\":{\"enabled\":true,\"channel\":\"OWNER_WEB\"},"
                + "\"15\":{\"enabled\":true,\"channel\":\"OWNER_WEB\"},"
                + "\"30\":{\"enabled\":true,\"channel\":\"OWNER_WEB\"}}}";
        mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(badChannel))
                .andExpect(status().isBadRequest());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_strategy", Integer.class));
    }

    // ── 4. 角色门禁：ROLE-001 不能修改，ROLE-002 不能查看 ────────────────────

    @Test
    void roleGuards() throws Exception {
        Auth manager = loginInternal("a-manager");
        Auth service = loginInternal("a-service");
        mockMvc.perform(get("/api/v1/collection-strategy").with(auth(service)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(manager)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(nodesJson(true, true, true, true)))
                .andExpect(status().isForbidden());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_strategy", Integer.class));
    }

    // ── 5. 停用节点：扫描不触达不推进；恢复启用后按既有防重处理 ──────────────

    @Test
    void disabledNode_scanSkips_thenEnabledNodeProcesses() throws Exception {
        when(notificationAdapter.sendOwnerReminder(any(UUID.class), any(UUID.class), any(UUID.class),
                any(UUID.class), anyString(), anyString())).thenReturn(UUID.randomUUID());
        Auth finance = loginInternal("a-finance");
        mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(nodesJson(false, true, true, true)))
                .andExpect(status().isOk());

        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        try (var ignored = com.propertyagent.server.shared.TenantContext.bind(
                new com.propertyagent.server.shared.TenantContext(TENANT, COMMUNITY, financeId))) {
            dailyScanService.processBillReminderInNewTransaction(TENANT, COMMUNITY, overdueBillInfo(), today);
        }
        Integer tasks = seed.queryForObject(
                "SELECT count(*) FROM collection_task WHERE tenant_id=? AND community_id=? AND bill_id=?::uuid",
                Integer.class, TENANT, COMMUNITY, billId.toString());
        assertEquals(1, tasks);
        Integer stageAfterDisabled = seed.queryForObject(
                "SELECT current_stage FROM collection_task WHERE bill_id=?::uuid", Integer.class, billId.toString());
        assertEquals(0, stageAfterDisabled);
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder", Integer.class));

        // 恢复启用节点 1 后同一账单扫描正常触达
        JsonNode current = json(mockMvc.perform(get("/api/v1/collection-strategy").with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        mockMvc.perform(put("/api/v1/collection-strategy")
                        .with(auth(finance)).header("If-Match", current.get("version").asText())
                        .contentType(MediaType.APPLICATION_JSON).content(nodesJson(true, true, true, true)))
                .andExpect(status().isOk());
        try (var ignored = com.propertyagent.server.shared.TenantContext.bind(
                new com.propertyagent.server.shared.TenantContext(TENANT, COMMUNITY, financeId))) {
            dailyScanService.processBillReminderInNewTransaction(TENANT, COMMUNITY, overdueBillInfo(), today);
        }
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder", Integer.class));
        Integer stageAfterEnabled = seed.queryForObject(
                "SELECT current_stage FROM collection_task WHERE bill_id=?::uuid", Integer.class, billId.toString());
        assertEquals(1, stageAfterEnabled);
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private String nodesJson(boolean n1, boolean n7, boolean n15, boolean n30) {
        return "{\"nodes\":{\"1\":{\"enabled\":" + n1 + ",\"channel\":\"OWNER_WEB\"},"
                + "\"7\":{\"enabled\":" + n7 + ",\"channel\":\"OWNER_WEB\"},"
                + "\"15\":{\"enabled\":" + n15 + ",\"channel\":\"OWNER_WEB\"},"
                + "\"30\":{\"enabled\":" + n30 + ",\"channel\":\"OWNER_WEB\"}}}";
    }

    private UUID insertInternal(String username, String role) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                id, TENANT, COMMUNITY, username, username, passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), id, TENANT, role);
        return id;
    }

    private record Auth(String session, String xsrf) { }

    private Auth loginInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + INTERNAL_PASSWORD + "\"}"))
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
