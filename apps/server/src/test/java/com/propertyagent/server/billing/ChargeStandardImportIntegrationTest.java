package com.propertyagent.server.billing;

import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 31 收费标准批量导入集成测试（TEST-BILL-31，真实 PostgreSQL）。
 *
 * <p>覆盖上传校验（READY/INVALID、逐行错误、批内重复、既有标准冲突）、
 * 确认原子性、幂等重放、If-Match、角色门禁与审计事件。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class ChargeStandardImportIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String INTERNAL_PASSWORD = "Finance@2026";
    private static final String HEADER = "name,feeType,billingPeriod,unitPrice,effectiveFrom,effectiveTo";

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
    @MockitoSpyBean com.propertyagent.server.billing.repository.BillingRepository billingRepositorySpy;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE charge_standard_import_batch, audit_event, payment_adjustment,"
                + "payment_allocation,payment,bill_preview,bill,charge_standard,agent_run,"
                + "conversation_control_event,intent,message,conversation,idempotency_record,"
                + "property_owner_binding,owner_contact_unit,property_unit,building,owner_account,owner_contact,"
                + "role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        insertInternal("finance", "ROLE-003");
        insertInternal("manager", "ROLE-001");
        insertInternal("service", "ROLE-002");
    }

    // ── 1. 上传合法 CSV → READY，上传不写 charge_standard ────────────────────

    @Test
    void uploadValidCsv_batchReady_withoutWritingStandards() throws Exception {
        Auth finance = loginInternal("finance");
        MockMultipartFile file = csvFile(HEADER,
                "物业费,PROPERTY_FEE,MONTH,1.5," + today(),
                "停车费,PARKING_FEE,YEAR,200.00," + today());

        JsonNode batch = json(mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(file).with(auth(finance)))
                .andExpect(status().isCreated()).andReturn());

        assertEquals("READY", batch.get("status").asText());
        assertEquals(2, batch.get("totalRows").asInt());
        assertEquals(2, batch.get("validRows").asInt());
        assertEquals(0, batch.get("errorCount").asInt());
        assertEquals("1.50", batch.get("rows").get(0).get("unitPrice").asText());
        assertNotNull(batch.get("version").asText());
        assertEquals(0, countStandards());
    }

    // ── 2. 确认 READY 批次 → 整批原子写入 + 审计事件 ─────────────────────────

    @Test
    void confirmReadyBatch_writesAllRows_andAuditsOnce() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER,
                "物业费,PROPERTY_FEE,MONTH,1.5," + today(),
                "停车费,PARKING_FEE,QUARTER,200," + today()));

        JsonNode confirmed = json(mockMvc.perform(post("/api/v1/charge-standards/import/"
                        + batch.get("id").asText() + "/confirm")
                        .with(auth(finance))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andReturn());

        assertEquals("CONFIRMED", confirmed.get("status").asText());
        assertNotNull(confirmed.get("confirmedAt").asText());
        assertEquals(2, countStandards());
        assertEquals(2, countActiveStandards());
        assertEquals(1, countAuditEvents());
        String fileName = seed.queryForObject(
                "SELECT context->>'fileName' FROM audit_event WHERE action='CHARGE_STANDARDS_IMPORTED'",
                String.class);
        String createdRows = seed.queryForObject(
                "SELECT context->>'createdRows' FROM audit_event WHERE action='CHARGE_STANDARDS_IMPORTED'",
                String.class);
        assertEquals("standards.csv", fileName);
        assertEquals("2", createdRows);
    }

    // ── 3. 上传含非法行 CSV → INVALID，逐行错误，确认被拒 ────────────────────

    @Test
    void uploadInvalidRows_batchInvalid_confirmRejected() throws Exception {
        Auth finance = loginInternal("finance");
        MockMultipartFile file = csvFile(HEADER,
                "物业费,WATER_FEE,MONTH,1.5," + today(),
                "停车费,PARKING_FEE,YEAR,-1," + today(),
                "物业费,PROPERTY_FEE,MONTH,1.5,2020-01-01",
                ",PROPERTY_FEE,MONTH,1.5," + today());

        JsonNode batch = json(mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(file).with(auth(finance)))
                .andExpect(status().isCreated()).andReturn());

        assertEquals("INVALID", batch.get("status").asText());
        assertEquals(4, batch.get("totalRows").asInt());
        assertEquals(0, batch.get("validRows").asInt());
        assertTrue(batch.get("errorCount").asInt() >= 4);
        assertTrue(batch.get("errors").toString().contains("INVALID_ENUM"));
        assertTrue(batch.get("errors").toString().contains("INVALID_NUMBER"));
        assertTrue(batch.get("errors").toString().contains("INVALID_DATE"));
        assertTrue(batch.get("errors").toString().contains("MISSING_FIELD"));
        assertEquals(0, countStandards());

        mockMvc.perform(post("/api/v1/charge-standards/import/" + batch.get("id").asText() + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isBadRequest());
    }

    // ── 4. 批内重复（name+feeType）→ DUPLICATE_IN_FILE，保留首条 ─────────────

    @Test
    void uploadDuplicateRowsInFile_markedDuplicate() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER,
                "物业费,PROPERTY_FEE,MONTH,1.5," + today(),
                "物业费,PROPERTY_FEE,MONTH,2.0," + today()));

        assertEquals("INVALID", batch.get("status").asText());
        assertEquals(1, batch.get("validRows").asInt());
        assertTrue(batch.get("errors").toString().contains("DUPLICATE_IN_FILE"));
    }

    // ── 5. 与既有 ACTIVE 标准同名同费型 → 冲突；停用后可导入 ─────────────────

    @Test
    void uploadConflictingWithActiveStandard_rejected_thenImportableAfterDisable() throws Exception {
        Auth finance = loginInternal("finance");
        createStandard(finance, "物业费", "PROPERTY_FEE", "1.5");

        JsonNode batch = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,2.0," + today()));
        assertEquals("INVALID", batch.get("status").asText());
        assertTrue(batch.get("errors").toString().contains("CHARGE_STANDARD_CONFLICT"));

        // 停用既有标准（ROLE-001 经理动作）后重新上传可 READY
        String standardId = seed.queryForObject(
                "SELECT id FROM charge_standard WHERE name='物业费' AND fee_type='PROPERTY_FEE'", String.class);
        String version = seed.queryForObject(
                "SELECT version FROM charge_standard WHERE id=?::uuid", String.class, UUID.fromString(standardId));
        Auth manager = loginInternal("manager");
        mockMvc.perform(post("/api/v1/charge-standards/" + standardId + "/disable")
                        .with(auth(manager)).header("If-Match", version))
                .andExpect(status().isOk());

        JsonNode ready = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,2.0," + today()));
        assertEquals("READY", ready.get("status").asText());
    }

    // ── 6. 确认幂等：同键重放返回原结果，不重复写入；异载荷 409 ──────────────

    @Test
    void confirm_idempotentReplay_andPayloadConflict() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5," + today()));
        String key = UUID.randomUUID().toString();

        mockMvc.perform(post("/api/v1/charge-standards/import/" + batch.get("id").asText() + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", key))
                .andExpect(status().isOk());
        assertEquals(1, countStandards());
        assertEquals(1, countAuditEvents());

        // 同键同载荷重放：返回已确认结果，不重复写入
        JsonNode replay = json(mockMvc.perform(post("/api/v1/charge-standards/import/"
                        + batch.get("id").asText() + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", key))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CONFIRMED", replay.get("status").asText());
        assertEquals(1, countStandards());
        assertEquals(1, countAuditEvents());

        // 同键异载荷（If-Match 参与哈希）：409
        mockMvc.perform(post("/api/v1/charge-standards/import/" + batch.get("id").asText() + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", key).header("If-Match", "0"))
                .andExpect(status().isConflict());
    }

    // ── 7. If-Match 版本不符 → 409；正确版本 → 200 ──────────────────────────

    @Test
    void confirm_ifMatchVersionGuard() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5," + today()));
        String batchId = batch.get("id").asText();
        String version = batch.get("version").asText();

        mockMvc.perform(post("/api/v1/charge-standards/import/" + batchId + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("If-Match", "999"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/charge-standards/import/" + batchId + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("If-Match", version))
                .andExpect(status().isOk());
        assertEquals(1, countStandards());
    }

    // ── 8. 确认时快照内出现新冲突 → 409 且批次保持 READY ─────────────────────

    @Test
    void confirm_conflictAppearedAfterUpload_409_andBatchStaysReady() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5," + today()));
        // 上传后另一个会话创建了同名标准
        createStandard(finance, "物业费", "PROPERTY_FEE", "9.9");

        mockMvc.perform(post("/api/v1/charge-standards/import/" + batch.get("id").asText() + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isConflict());

        JsonNode current = json(mockMvc.perform(get("/api/v1/charge-standards/import/"
                        + batch.get("id").asText()).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("READY", current.get("status").asText());
        assertEquals(1, countStandards());
    }

    // ── 9. 写入失败 → 全批回滚置 FAILED，无部分数据、无审计 ──────────────────

    @Test
    void confirm_writeFailure_rollsBack_andMarksFailed() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER,
                "物业费,PROPERTY_FEE,MONTH,1.5," + today(),
                "停车费,PARKING_FEE,MONTH,200," + today()));

        doAnswer(invocation -> {
            invocation.callRealMethod();
            return null;
        }).doThrow(new RuntimeException("simulated write failure"))
                .when(billingRepositorySpy).insertChargeStandard(any());

        mockMvc.perform(post("/api/v1/charge-standards/import/" + batch.get("id").asText() + "/confirm")
                        .with(auth(finance)).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isInternalServerError());

        assertEquals(0, countStandards());
        assertEquals("FAILED", seed.queryForObject(
                "SELECT status FROM charge_standard_import_batch WHERE id=?::uuid",
                String.class, UUID.fromString(batch.get("id").asText())));
        assertEquals(0, countAuditEvents());
        verify(billingRepositorySpy, times(2)).insertChargeStandard(any());
    }

    // ── 10. 行数/文件大小上限与角色门禁 ─────────────────────────────────────

    @Test
    void upload_limits_andRoleGuards() throws Exception {
        Auth finance = loginInternal("finance");
        Auth manager = loginInternal("manager");
        Auth service = loginInternal("service");

        // ROLE-001 / ROLE-002 上传被拒
        mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5," + today()))
                        .with(auth(manager)))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5," + today()))
                        .with(auth(service)))
                .andExpect(status().isForbidden());

        // >500 行 → 400
        String[] lines = new String[502];
        lines[0] = HEADER;
        for (int i = 1; i <= 501; i++) {
            lines[i] = "标准" + i + ",PROPERTY_FEE,MONTH,1.5," + today();
        }
        mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(csvFile(lines)).with(auth(finance)))
                .andExpect(status().isBadRequest());

        // >2 MiB → 413
        byte[] big = new byte[2 * 1024 * 1024 + 1];
        mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(new MockMultipartFile("file", "standards.csv", "text/csv", big))
                        .with(auth(finance)))
                .andExpect(status().isPayloadTooLarge());

        // 空文件 → 400
        mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(new MockMultipartFile("file", "standards.csv", "text/csv", new byte[0]))
                        .with(auth(finance)))
                .andExpect(status().isBadRequest());

        // ROLE-002 确认同样被拒（上传合法批次后）
        JsonNode batch = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5," + today()));
        mockMvc.perform(post("/api/v1/charge-standards/import/" + batch.get("id").asText() + "/confirm")
                        .with(auth(service)).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
    }

    // ── 11. 过期生效日期 → INVALID（历史价格不支持补录）──────────────────────

    @Test
    void uploadPastEffectiveFrom_rejected() throws Exception {
        Auth finance = loginInternal("finance");
        JsonNode batch = upload(finance, csvFile(HEADER, "物业费,PROPERTY_FEE,MONTH,1.5,2020-01-01"));
        assertEquals("INVALID", batch.get("status").asText());
        assertTrue(batch.get("errors").toString().contains("不得早于当日"));
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private JsonNode upload(Auth auth, MockMultipartFile file) throws Exception {
        return json(mockMvc.perform(multipart("/api/v1/charge-standards/import")
                        .file(file).with(auth(auth)))
                .andExpect(status().isCreated()).andReturn());
    }

    private static String today() {
        return java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString();
    }

    private MockMultipartFile csvFile(String... lines) {
        return new MockMultipartFile("file", "standards.csv", "text/csv",
                String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
    }

    private int countStandards() {
        Integer value = seed.queryForObject(
                "SELECT count(*) FROM charge_standard WHERE tenant_id=? AND community_id=?",
                Integer.class, TENANT, COMMUNITY);
        return value == null ? 0 : value;
    }

    private int countActiveStandards() {
        Integer value = seed.queryForObject(
                "SELECT count(*) FROM charge_standard WHERE tenant_id=? AND community_id=? AND status='ACTIVE'",
                Integer.class, TENANT, COMMUNITY);
        return value == null ? 0 : value;
    }

    private long countAuditEvents() {
        Long value = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='CHARGE_STANDARDS_IMPORTED'", Long.class);
        return value == null ? 0 : value;
    }

    private JsonNode createStandard(Auth auth, String name, String feeType, String unitPrice) throws Exception {
        return json(mockMvc.perform(post("/api/v1/charge-standards")
                        .with(auth(auth)).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"feeType\":\"" + feeType
                                + "\",\"unitPrice\":" + unitPrice
                                + ",\"billingPeriod\":\"MONTH\",\"effectiveFrom\":\"" + today() + "\"}"))
                .andExpect(status().isCreated()).andReturn());
    }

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
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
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
