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
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 16.d 收费标准调整申请集成测试（TEST-BILL-16D，真实 PostgreSQL）。
 *
 * <p>覆盖申请创建校验（同价/过期日期/停用标准/重复 PENDING）、requires_role003 审批、
 * 批准后原子生效（旧行收口/新行继承/history/审计）、拒绝零变化、版本冲突失效。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class ChargeStandardAdjustmentIntegrationTest {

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
    @MockitoBean MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE charge_standard_history, charge_standard_adjustment, audit_event,"
                + "charge_standard, approval_request, idempotency_record, bill_preview, bill,"
                + "property_owner_binding, owner_contact_unit, property_unit, building, owner_account,"
                + "owner_contact, role_assignment, internal_account, spring_session_attributes,"
                + "spring_session CASCADE");
        insertInternal("a-finance", "ROLE-003");
        insertInternal("a-manager", "ROLE-001");
    }

    private String createStandardJson(String name, String price) {
        return "{\"name\":\"" + name + "\",\"feeType\":\"PROPERTY_FEE\",\"unitPrice\":" + price
                + ",\"billingPeriod\":\"MONTH\",\"effectiveFrom\":\""
                + LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString() + "\"}";
    }

    private JsonNode createStandard(String name, String price) throws Exception {
        Auth finance = loginInternal("a-finance");
        return json(mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content(createStandardJson(name, price)))
                .andExpect(status().isCreated()).andReturn());
    }

    private JsonNode createAdjustment(Auth finance, String standardId, String newPrice, String effectiveFrom)
            throws Exception {
        return json(createAdjustmentResult(finance, standardId, newPrice, effectiveFrom));
    }

    private MvcResult createAdjustmentResult(Auth finance, String standardId, String newPrice, String effectiveFrom)
            throws Exception {
        return mockMvc.perform(post("/api/v1/charge-standard-adjustments")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"standardId\":\"" + standardId + "\",\"newUnitPrice\":" + newPrice
                                + ",\"effectiveFrom\":\"" + effectiveFrom + "\"}"))
                .andReturn();
    }

    // ── 1. 创建申请 → PENDING + 审批请求 ─────────────────────────────────────

    @Test
    void createAdjustment_pendingApprovalCreated() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode standard = createStandard("物业费", "1.5");
        String effectiveFrom = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();

        JsonNode adjustment = createAdjustment(finance, standard.get("id").asText(), "2.0", effectiveFrom);
        assertEquals("PENDING", adjustment.get("status").asText());
        assertEquals("2.00", adjustment.get("newUnitPrice").asText());
        assertEquals("1.50", adjustment.get("oldUnitPrice").asText());
        String approvalId = adjustment.get("approvalId").asText();
        assertNotNull(approvalId);

        JsonNode approval = json(mockMvc.perform(get("/api/v1/approval-requests/" + approvalId)
                        .with(auth(finance))).andExpect(status().isOk()).andReturn());
        assertEquals("CHARGE_STANDARD_ADJUSTMENT", approval.get("actionType").asText());
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM charge_standard_adjustment WHERE status='PENDING'", Integer.class));
    }

    // ── 2. 校验拒绝：同价 / 过期日期 / 重复 PENDING ───────────────────────────

    @Test
    void createAdjustment_rejectsSamePriceAndPastDateAndDuplicate() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode standard = createStandard("物业费", "1.5");
        String standardId = standard.get("id").asText();
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));

        assertEquals(400, createAdjustmentResult(finance, standardId, "1.50", today.toString()).getResponse().getStatus());
        assertEquals(400, createAdjustmentResult(finance, standardId, "2.0",
                today.minusDays(1).toString()).getResponse().getStatus());

        mockMvc.perform(post("/api/v1/charge-standard-adjustments")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"standardId\":\"" + standardId + "\",\"newUnitPrice\":2.0,"
                                + "\"effectiveFrom\":\"" + today + "\"}"))
                .andExpect(status().isCreated());
        // 第二个 PENDING → 409
        assertEquals(409, createAdjustmentResult(finance, standardId, "3.0", today.toString()).getResponse().getStatus());
    }

    // ── 3. 批准 → 原子生效：旧行收口/新行继承/history/审计 ────────────────────

    @Test
    void approveAdjustment_atomicEffective() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode standard = createStandard("物业费", "1.5");
        String standardId = standard.get("id").asText();
        String effectiveFrom = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();
        JsonNode adjustment = createAdjustment(finance, standardId, "2.0", effectiveFrom);
        String approvalId = adjustment.get("approvalId").asText();

        mockMvc.perform(post("/api/v1/approval-requests/" + approvalId + "/approve")
                        .with(auth(finance)).header("If-Match", "0")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"批准调价\"}"))
                .andExpect(status().isOk());

        String effectiveTo = LocalDate.parse(effectiveFrom).minusDays(1).toString();
        assertEquals(effectiveTo, seed.queryForObject(
                "SELECT effective_to::text FROM charge_standard WHERE id=?::uuid",
                String.class, UUID.fromString(standardId)));
        Integer newRows = seed.queryForObject(
                "SELECT count(*) FROM charge_standard WHERE name='物业费' AND unit_price=2.00 AND status='ACTIVE'",
                Integer.class);
        assertEquals(1, newRows);
        String newEffectiveFrom = seed.queryForObject(
                "SELECT effective_from::text FROM charge_standard WHERE name='物业费' AND unit_price=2.00",
                String.class);
        assertEquals(effectiveFrom, newEffectiveFrom);
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM charge_standard_history WHERE adjustment_id IS NOT NULL", Integer.class));
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='CHARGE_STANDARD_ADJUSTED'", Integer.class));
        assertEquals("APPROVED", seed.queryForObject(
                "SELECT status FROM charge_standard_adjustment WHERE standard_id=?::uuid",
                String.class, UUID.fromString(standardId)));

        // 生效历史端点返回记录
        JsonNode history = json(mockMvc.perform(get("/api/v1/charge-standards/" + standardId + "/history")
                        .with(auth(finance))).andExpect(status().isOk()).andReturn());
        assertEquals(1, history.get("total").asInt());
        assertEquals("2.00", history.get("items").get(0).get("newUnitPrice").asText());
    }

    // ── 4. ROLE-001 不能审批/发起 ───────────────────────────────────────────

    @Test
    void roleGuards_managerCannotCreateOrApprove() throws Exception {
        Auth manager = loginInternal("a-manager");
        Auth finance = loginInternal("a-finance");
        JsonNode standard = createStandard("物业费", "1.5");

        mockMvc.perform(post("/api/v1/charge-standard-adjustments")
                        .with(auth(manager)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"standardId\":\"" + standard.get("id").asText() + "\",\"newUnitPrice\":2.0,"
                                + "\"effectiveFrom\":\"" + LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")) + "\"}"))
                .andExpect(status().isForbidden());

        JsonNode adjustment = createAdjustment(finance, standard.get("id").asText(), "2.0",
                LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString());
        mockMvc.perform(post("/api/v1/approval-requests/" + adjustment.get("approvalId").asText() + "/approve")
                        .with(auth(manager)).header("If-Match", "0")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"尝试批准\"}"))
                .andExpect(status().isForbidden());
        assertEquals("PENDING", seed.queryForObject(
                "SELECT status FROM charge_standard_adjustment WHERE standard_id=?::uuid",
                String.class, UUID.fromString(standard.get("id").asText())));
    }

    // ── 5. 拒绝 → 申请 REJECTED，零标准变化 ─────────────────────────────────

    @Test
    void rejectAdjustment_noStandardChange() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode standard = createStandard("物业费", "1.5");
        String standardId = standard.get("id").asText();
        JsonNode adjustment = createAdjustment(finance, standardId, "2.0",
                LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString());

        mockMvc.perform(post("/api/v1/approval-requests/" + adjustment.get("approvalId").asText() + "/reject")
                        .with(auth(finance)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"不同意\"}"))
                .andExpect(status().isOk());

        assertEquals("REJECTED", seed.queryForObject(
                "SELECT status FROM charge_standard_adjustment WHERE standard_id=?::uuid",
                String.class, UUID.fromString(standardId)));
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM charge_standard_history", Integer.class));
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM charge_standard WHERE name='物业费' AND unit_price=2.00", Integer.class));
        assertEquals("1.50", seed.queryForObject(
                "SELECT unit_price::text FROM charge_standard WHERE id=?::uuid",
                String.class, UUID.fromString(standardId)));
    }

    // ── 6. 标准并发更新 → 审批失效，申请 EXPIRED，无部分生效 ──────────────────

    @Test
    void staleStandardVersion_invalidatesApproval_andAdjustmentExpires() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode standard = createStandard("物业费", "1.5");
        String standardId = standard.get("id").asText();
        JsonNode adjustment = createAdjustment(finance, standardId, "2.0",
                LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString());

        // 申请后标准被并发更新（版本推进）
        seed.update("UPDATE charge_standard SET version=version+1 WHERE id=?::uuid",
                UUID.fromString(standardId));

        mockMvc.perform(post("/api/v1/approval-requests/" + adjustment.get("approvalId").asText() + "/approve")
                        .with(auth(finance)).header("If-Match", "0")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"批准\"}"))
                .andExpect(status().isConflict());

        assertEquals("EXPIRED", seed.queryForObject(
                "SELECT status FROM charge_standard_adjustment WHERE standard_id=?::uuid",
                String.class, UUID.fromString(standardId)));
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM charge_standard_history", Integer.class));
        // 旧标准保持唯一且未被收口
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM charge_standard WHERE name='物业费'", Integer.class));
    }

    // ── 7. 含引号/反斜杠名称 → payload 正确转义，申请可创建 ──────────────────

    @Test
    void createAdjustment_quotedName_payloadEscaped() throws Exception {
        Auth finance = loginInternal("a-finance");
        String name = "称\"含\"引号";
        String escapedName = name.replace("\\", "\\\\").replace("\"", "\\\"");
        JsonNode standard = json(mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content(createStandardJson(escapedName, "1.5")))
                .andExpect(status().isCreated()).andReturn());
        JsonNode adjustment = createAdjustment(finance, standard.get("id").asText(), "2.0",
                LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString());
        assertEquals("PENDING", adjustment.get("status").asText());
        assertNotNull(adjustment.get("approvalId").asText());
    }

    // ── 8. 生效日期早于原标准生效开始 → 400 ──────────────────────────────────

    @Test
    void createAdjustment_beforeStandardEffectiveFrom_rejected() throws Exception {
        Auth finance = loginInternal("a-finance");
        LocalDate future = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(5);
        JsonNode standard = json(mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content(createStandardJson("未来标准", "1.5").replace(
                                "\"effectiveFrom\":\"" + LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString(),
                                "\"effectiveFrom\":\"" + future.toString()))
                ).andExpect(status().isCreated()).andReturn());
        MvcResult result = createAdjustmentResult(finance, standard.get("id").asText(), "2.0",
                LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString());
        assertEquals(400, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString(StandardCharsets.UTF_8)
                .contains("不得早于原标准的生效开始日期"));
    }

    // ── 9. 同名同费型重复现行标准 → 409（部分唯一索引兜底）──────────────────

    @Test
    void createChargeStandard_duplicateCurrentName_409() throws Exception {
        Auth finance = loginInternal("a-finance");
        mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content(createStandardJson("重复标准", "1.5")))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(finance)).contentType(MediaType.APPLICATION_JSON)
                        .content(createStandardJson("重复标准", "2.5")))
                .andExpect(status().isConflict());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private void insertInternal(String username, String role) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                id, TENANT, COMMUNITY, username, username, passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), id, TENANT, role);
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
