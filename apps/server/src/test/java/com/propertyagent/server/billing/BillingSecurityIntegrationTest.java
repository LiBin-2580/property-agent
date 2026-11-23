package com.propertyagent.server.billing;

import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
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

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.postgresql.util.PGobject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M6 billing 跨 Tenant 安全矩阵 + 业主账单安全（TEST-SEC-009）。
 *
 * <p>Tenant A 以 finance/manager/owner 身份访问 Tenant B 的 billing 对象，
 * 验证全部端点 404/403 不泄露存在性，与随机不存在 ID 响应逐字段一致；
 * 越权拒绝路径输出结构化安全日志（security_event + result=DENIED）。</p>
 *
 * <p>TEST-SEC-009：主要缴费责任人敏感字段可见性、非责任人字段完全不包含、
 * 切换责任人后可见性立即变化、listOwnerBills 只返回当前绑定房屋。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class BillingSecurityIntegrationTest {

    // ---------- Tenant A（种子租户，与 V3 基线一致） ----------
    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";
    private static final String BUILDING_A = "33333333-3333-3333-3333-333333333333";
    private static final String UNIT_A = "44444444-4444-4444-4444-444444444444";
    private static final String CONTACT_A = "77777777-7777-7777-7777-777777777777";
    private static final String OWNER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String FINANCE_A_ID = "aaaaaaaa-0000-0000-0000-000000000001";
    private static final String MANAGER_A_ID = "aaaaaaaa-0000-0000-0000-000000000002";
    private static final String CS_A_ID = "aaaaaaaa-0000-0000-0000-000000000003";
    private static final String AUDITOR_A_ID = "aaaaaaaa-0000-0000-0000-000000000004";
    private static final String STANDARD_A = "aaaaaaaa-1000-0000-0000-000000000001";
    private static final String PREVIEW_A = "aaaaaaaa-2000-0000-0000-000000000001";
    private static final String BILL_A = "99999999-9999-9999-9999-999999999999";
    private static final String PAYMENT_A = "aaaaaaaa-3000-0000-0000-000000000001";
    private static final String ALLOC_A = "aaaaaaaa-4000-0000-0000-000000000001";
    private static final String ADJUST_A = "aaaaaaaa-5000-0000-0000-000000000001";

    // ---------- TEST-SEC-009 辅助：第二单位与双绑定 ----------
    private static final String UNIT_A2 = "44444444-4444-4444-4444-444444444445";
    private static final String BILL_A2 = "99999999-9999-9999-9999-999999999998";
    private static final String CONTACT_A2 = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeee1";
    private static final String OWNER_A2 = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeee2";

    // ---------- Tenant B（跨 Tenant 隔离断言对象） ----------
    private static final String TENANT_B = "dddddddd-dddd-dddd-dddd-dddddddddddd";
    private static final String COMMUNITY_B = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
    private static final String BUILDING_B = "ffffffff-ffff-ffff-ffff-ffffffffffff";
    private static final String UNIT_B = "11111111-2222-3333-4444-555555555555";
    private static final String CONTACT_B = "11111111-3333-4444-5555-666666666666";
    private static final String OWNER_B = "11111111-4444-5555-6666-777777777777";
    private static final String FINANCE_B_ID = "bbbbbbbb-0000-0000-0000-000000000001";
    private static final String MANAGER_B_ID = "bbbbbbbb-0000-0000-0000-000000000002";
    private static final String STANDARD_B = "bbbbbbbb-1000-0000-0000-000000000001";
    private static final String PREVIEW_B = "bbbbbbbb-2000-0000-0000-000000000001";
    private static final String BILL_B = "11111111-9999-aaaa-bbbb-cccccccccccc";
    private static final String PAYMENT_B = "bbbbbbbb-3000-0000-0000-000000000001";
    private static final String ALLOC_B = "bbbbbbbb-4000-0000-0000-000000000001";
    private static final String ADJUST_B = "bbbbbbbb-5000-0000-0000-000000000001";

    private static final String FINANCE_PWD = "Finance@2026";
    private static final String OWNER_PWD = "Owner@2026";
    private static final Map<String, String> HASH_CACHE = new ConcurrentHashMap<>();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
        registry.add("spring.task.scheduling.enabled", () -> "false");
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

        // ---------- Tenant B 基础设施 ----------
        seed.update("DELETE FROM community WHERE tenant_id=?", uuid(TENANT_B));
        seed.update("DELETE FROM tenant WHERE id=?", uuid(TENANT_B));
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?)", uuid(TENANT_B), "租户B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                uuid(COMMUNITY_B), uuid(TENANT_B), "B小区", "ACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                uuid(BUILDING_B), uuid(TENANT_B), uuid(COMMUNITY_B), "B栋", "BB01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                uuid(UNIT_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(BUILDING_B), "B-101", 80.00);
        insertOwner(OWNER_B, CONTACT_B, uuid(TENANT_B), uuid(COMMUNITY_B), "赵六", "13800000020");
        insertInternalAccount(FINANCE_B_ID, uuid(TENANT_B), uuid(COMMUNITY_B), "b-finance", "ROLE-003");
        insertInternalAccount(MANAGER_B_ID, uuid(TENANT_B), uuid(COMMUNITY_B), "b-manager", "ROLE-001");

        // Tenant B 收费标准
        seed.update("INSERT INTO charge_standard(id,tenant_id,community_id,name,fee_type,unit_price,billing_period,"
                + "effective_from,status,version) VALUES(?,?,?,?,?,?,?,?,?,0)",
                uuid(STANDARD_B), uuid(TENANT_B), uuid(COMMUNITY_B),
                "B物业费", "PROPERTY_FEE", 2.00, "MONTH", LocalDate.of(2026, 1, 1), "ACTIVE");

        // Tenant B bill_preview（ACTIVE，expires_at = NOW + 30min）
        seed.update("INSERT INTO bill_preview(id,tenant_id,community_id,fee_type,period_start,period_end,"
                + "items,error_count,expires_at,status,created_by,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW())",
                uuid(PREVIEW_B), uuid(TENANT_B), uuid(COMMUNITY_B),
                "PROPERTY_FEE", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 30),
                jsonb("[{\"unitId\":\"" + UNIT_B + "\",\"basis\":\"80.0㎡ × 2.00元/㎡·月 × 3月\",\"amount\":\"480\",\"ok\":true}]"),
                0, java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(1800)),
                "ACTIVE", uuid(OWNER_B));

        // Tenant B confirmed bill（到期日过去 → 欠费）
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,basis,confirmed_at,version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                uuid(BILL_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(UNIT_B),
                "BILL-B-001", "PROPERTY_FEE", 800.00, 0.00, 800.00,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 15),
                "CONFIRMED_UNPAID", "80.0㎡ × 2.50元/㎡·月 × 4月", java.sql.Timestamp.from(java.time.Instant.now()));

        // Tenant B payment + allocation + adjustment
        seed.update("INSERT INTO payment(id,tenant_id,community_id,amount,paid_at,method,operator_id,version) VALUES(?,?,?,?,?,?,?,0)",
                uuid(PAYMENT_B), uuid(TENANT_B), uuid(COMMUNITY_B),
                400.00, java.sql.Timestamp.valueOf("2026-02-01 10:00:00"), "CASH", uuid(FINANCE_B_ID));
        seed.update("INSERT INTO payment_allocation(id,tenant_id,community_id,payment_id,bill_id,amount) VALUES(?,?,?,?,?,?)",
                uuid(ALLOC_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(PAYMENT_B), uuid(BILL_B), 400.00);
        seed.update("INSERT INTO payment_adjustment(id,tenant_id,community_id,payment_id,bill_id,type,amount,reason,operator_id,version) VALUES(?,?,?,?,?,?,?,?,?,0)",
                uuid(ADJUST_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(PAYMENT_B), uuid(BILL_B),
                "REVERSAL", 50.00, "B测试冲销", uuid(FINANCE_B_ID));

        // ---------- Tenant A 基础设施（种子租户） ----------
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)"
                + " ON CONFLICT(id) DO UPDATE SET name=?,status=?",
                uuid(COMMUNITY_A), uuid(TENANT_A), "A小区", "ACTIVE", "A小区", "ACTIVE");
        insertInternalAccount(FINANCE_A_ID, uuid(TENANT_A), uuid(COMMUNITY_A), "a-finance", "ROLE-003");
        insertInternalAccount(MANAGER_A_ID, uuid(TENANT_A), uuid(COMMUNITY_A), "a-manager", "ROLE-001");
        insertInternalAccount(CS_A_ID, uuid(TENANT_A), uuid(COMMUNITY_A), "a-cs", "ROLE-002");
        insertInternalAccount(AUDITOR_A_ID, uuid(TENANT_A), uuid(COMMUNITY_A), "a-auditor", "ROLE-005");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                uuid(BUILDING_A), uuid(TENANT_A), uuid(COMMUNITY_A), "A栋", "A01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                uuid(UNIT_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(BUILDING_A), "A-101", 100.00);
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                uuid(UNIT_A2), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(BUILDING_A), "A-102", 89.50);

        // Owner A（主要缴费责任人）绑定 UNIT_A
        insertOwner(OWNER_A, CONTACT_A, uuid(TENANT_A), uuid(COMMUNITY_A), "张三", "13800000001");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                UUID.randomUUID(), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), uuid(OWNER_A), true, LocalDate.of(2026, 1, 1));

        // TEST-SEC-009 切换责任人：第二业主绑定 UNIT_A2 + 双绑定
        insertOwner(OWNER_A2, CONTACT_A2, uuid(TENANT_A), uuid(COMMUNITY_A), "李四", "13800000010");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                UUID.randomUUID(), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), uuid(OWNER_A2), false, LocalDate.of(2026, 1, 1));
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                UUID.randomUUID(), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A2), uuid(OWNER_A2), true, LocalDate.of(2026, 1, 1));

        // Tenant A 收费标准
        seed.update("INSERT INTO charge_standard(id,tenant_id,community_id,name,fee_type,unit_price,billing_period,"
                + "effective_from,status,version,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                uuid(STANDARD_A), uuid(TENANT_A), uuid(COMMUNITY_A),
                "A物业费", "PROPERTY_FEE", 1.50, "MONTH", LocalDate.of(2026, 1, 1), "ACTIVE", 0, uuid(FINANCE_A_ID));

        // Tenant A bill_preview
        seed.update("INSERT INTO bill_preview(id,tenant_id,community_id,fee_type,period_start,period_end,"
                + "items,error_count,expires_at,status,created_by,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW())",
                uuid(PREVIEW_A), uuid(TENANT_A), uuid(COMMUNITY_A),
                "PROPERTY_FEE", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 31),
                jsonb("[{\"unitId\":\"" + UNIT_A + "\",\"basis\":\"100.0㎡ × 1.50元/㎡·月 × 3月\",\"amount\":\"450\",\"ok\":true}]"),
                0, java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(1800)),
                "ACTIVE", uuid(FINANCE_A_ID));

        // Tenant A confirmed bill（到期日过去 → 欠费）
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,basis,confirmed_at,version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                uuid(BILL_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A),
                "BILL-A-001", "PROPERTY_FEE", 1000.00, 500.00, 500.00,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 15),
                "PARTIALLY_PAID", "100.0㎡ × 1.50元/㎡·月 × 6月", java.sql.Timestamp.from(java.time.Instant.now()));

        // Tenant A second bill（UNIT_A2，用于 listOwnerBills 范围验证）
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,basis,confirmed_at,version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                uuid(BILL_A2), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A2),
                "BILL-A-002", "PROPERTY_FEE", 450.00, 0.00, 450.00,
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 15),
                "CONFIRMED_UNPAID", "89.5㎡ × 1.50元/㎡·月 × 3月", java.sql.Timestamp.from(java.time.Instant.now()));

        // Tenant A payment + allocation + adjustment（关联 BILL_A）
        seed.update("INSERT INTO payment(id,tenant_id,community_id,amount,paid_at,method,reference,note,operator_id,version) VALUES(?,?,?,?,?,?,?,?,?,0)",
                uuid(PAYMENT_A), uuid(TENANT_A), uuid(COMMUNITY_A),
                500.00, java.sql.Timestamp.valueOf("2026-02-01 09:00:00"), "BANK_TRANSFER", "BANK-001", "首次缴费", uuid(FINANCE_A_ID));
        seed.update("INSERT INTO payment_allocation(id,tenant_id,community_id,payment_id,bill_id,amount) VALUES(?,?,?,?,?,?)",
                uuid(ALLOC_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(PAYMENT_A), uuid(BILL_A), 500.00);
        seed.update("INSERT INTO payment_adjustment(id,tenant_id,community_id,payment_id,bill_id,type,amount,reason,operator_id,version) VALUES(?,?,?,?,?,?,?,?,?,0)",
                uuid(ADJUST_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(PAYMENT_A), uuid(BILL_A),
                "CORRECTION", 100.00, "金额修正", uuid(FINANCE_A_ID));
    }

    // =====================================================================
    //  Item A: M6 跨 Tenant 安全矩阵
    // =====================================================================

    // ---------- 1. 收费标准 ----------

    @Test
    void chargeStandard_updateDisableList_tenantB_returns404OrEmpty(CapturedOutput output) throws Exception {
        Auth finance = loginInternal("a-finance");
        Auth manager = loginInternal("a-manager");

        // update Tenant B standard → 404（ROLE-003 可写）
        assertNotFound(putJson(finance, "/api/v1/charge-standards/" + STANDARD_B,
                "{\"name\":\"X\",\"unitPrice\":9.99,\"billingPeriod\":\"MONTH\"}", "If-Match", "0"),
                "updateStandard(B)");

        // disable Tenant B standard → 404（ROLE-001 可停用）
        assertNotFound(postWithHeader(manager, "/api/v1/charge-standards/" + STANDARD_B + "/disable", "If-Match", "0"),
                "disableStandard(B)");

        // list 不出现 Tenant B standard
        JsonNode list = json(mockMvc.perform(get("/api/v1/charge-standards").with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        for (JsonNode item : list.get("items")) {
            assertFalse(STANDARD_B.equals(item.get("id").asText()),
                    "listChargeStandards 不得返回 Tenant B 标准");
        }

        // 越权与不存在响应逐字段一致（charge_standard 无单条 GET，用 PUT 对比）
        MockHttpServletResponse bResp = putJson(finance, "/api/v1/charge-standards/" + STANDARD_B,
                "{\"name\":\"X\",\"unitPrice\":9.99,\"billingPeriod\":\"MONTH\"}", "If-Match", "0");
        MockHttpServletResponse randomResp = putJson(finance, "/api/v1/charge-standards/" + UUID.randomUUID(),
                "{\"name\":\"X\",\"unitPrice\":9.99,\"billingPeriod\":\"MONTH\"}", "If-Match", "0");
        JsonNode bBody = readJson(bResp);
        JsonNode randomBody = readJson(randomResp);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBody.get(field).asText(), randomBody.get(field).asText(),
                    "Tenant B 与不存在标准响应必须逐字段一致：" + field);
        }

        // 跨 Tenant 拒绝路径输出结构化安全日志（P005 line 179 / System Design §6.3）
        assertSecurityEventLog(output, FINANCE_A_ID, "charge_standard", STANDARD_B, "update");
    }

    @Test
    void chargeStandard_keywordSearch_enforcesRoleTenantAndCommunityScope() throws Exception {
        Auth finance = loginInternal("a-finance");
        Auth manager = loginInternal("a-manager");
        Auth service = loginInternal("a-cs");
        Auth auditor = loginInternal("a-auditor");
        Auth owner = loginOwner("13800000001");
        UUID otherCommunityId = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                otherCommunityId, uuid(TENANT_A), "A其他小区", "INACTIVE");
        seed.update("INSERT INTO charge_standard(id,tenant_id,community_id,name,fee_type,unit_price,billing_period,"
                        + "effective_from,status,version) VALUES(?,?,?,?,?,?,?,?,?,0)",
                UUID.randomUUID(), uuid(TENANT_A), otherCommunityId, "其他小区私密费", "PROPERTY_FEE",
                9.00, "MONTH", LocalDate.of(2026, 1, 1), "ACTIVE");

        for (Auth allowed : List.of(finance, manager)) {
            JsonNode page = json(mockMvc.perform(get("/api/v1/charge-standards").with(auth(allowed))
                            .param("keyword", "物业费").param("offset", "0").param("limit", "20"))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(1, page.get("total").asInt());
            assertEquals(STANDARD_A, page.get("items").get(0).get("id").asText());
            JsonNode communityLeak = json(mockMvc.perform(get("/api/v1/charge-standards").with(auth(allowed))
                            .param("keyword", "其他小区私密费"))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(0, communityLeak.get("total").asInt());
            assertEquals(0, communityLeak.get("items").size());
        }
        mockMvc.perform(get("/api/v1/charge-standards")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/charge-standards").with(auth(service))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/charge-standards").with(auth(owner))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/charge-standards").with(auth(auditor))).andExpect(status().isForbidden());
    }

    // ---------- 2. 预览/生成 ----------

    @Test
    void previewGenerate_tenantB_returns404() throws Exception {
        Auth finance = loginInternal("a-finance");

        // preview 指定 Tenant B unitId → 404
        assertNotFound(postJson(finance, "/api/v1/bills/preview",
                "{\"feeType\":\"PROPERTY_FEE\",\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-03-31\","
                        + "\"unitIds\":[\"" + UNIT_B + "\"]}"),
                "preview(B unitId)");

        // generate Tenant B previewId → 404
        assertNotFound(postJsonWithKey(finance, "/api/v1/bills/generate",
                "{\"previewId\":\"" + PREVIEW_B + "\"}", "gen-b-sec"),
                "generate(B previewId)");
    }

    // ---------- 3. 账单查询 ----------

    @Test
    void billQuery_listAndDetail_tenantB_returns404OrEmpty() throws Exception {
        Auth finance = loginInternal("a-finance");

        // list 不出现 Tenant B bill
        JsonNode billList = json(mockMvc.perform(get("/api/v1/bills").with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        for (JsonNode item : billList.get("items")) {
            assertFalse(BILL_B.equals(item.get("id").asText()),
                    "listBills 不得返回 Tenant B 账单");
        }

        // get Tenant B billId → 404
        assertNotFound(authGet(finance, "/api/v1/bills/" + BILL_B), "getBill(B)");
        assertBIdMatchesRandom(finance, "/api/v1/bills/" + BILL_B, "GET");
    }

    @Test
    void staffBillingReads_followCurrentRolesInTheSameSession() throws Exception {
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), uuid(FINANCE_A_ID), uuid(TENANT_A), "ROLE-002");
        insertInternalAccount(UUID.randomUUID().toString(), uuid(TENANT_A), uuid(COMMUNITY_A),
                "a-finance-control", "ROLE-003");
        Auth finance = loginInternal("a-finance");
        Auth financeControl = loginInternal("a-finance-control");
        Auth manager = loginInternal("a-manager");
        List<String> reads = List.of(
                "/api/v1/bills",
                "/api/v1/bills/" + BILL_A,
                "/api/v1/payments/" + PAYMENT_A,
                "/api/v1/billing/arrears",
                "/api/v1/billing/stats/collection-rate?periodStart=2026-01-01&periodEnd=2026-12-31",
                "/api/v1/billing/stats/trend");

        for (String read : reads) {
            assertEquals(200, authGet(finance, read).getStatus(), read);
        }

        assertEquals(1, seed.update("UPDATE role_assignment SET effective_to = now()"
                        + " WHERE tenant_id = ? AND account_id = ? AND role = ? AND effective_to IS NULL",
                uuid(TENANT_A), uuid(FINANCE_A_ID), "ROLE-003"));
        for (String read : reads) {
            MockHttpServletResponse denied = authGet(finance, read);
            assertEquals(403, denied.getStatus(), read);
            assertEquals("FORBIDDEN", readJson(denied).get("code").asText(), read);
            assertEquals(200, authGet(financeControl, read).getStatus(), read);
            assertEquals(200, authGet(manager, read).getStatus(), read);
        }

        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), uuid(FINANCE_A_ID), uuid(TENANT_A), "ROLE-003");
        for (String read : reads) {
            assertEquals(200, authGet(finance, read).getStatus(), read);
        }
    }

    @Test
    void staffBillingReads_sameSessionRequiresCurrentCommunityMembership() throws Exception {
        Auth finance = loginInternal("a-finance");
        UUID otherCommunity = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                otherCommunity, uuid(TENANT_A), "A其他小区", "INACTIVE");
        assertEquals(1, seed.update("UPDATE internal_account SET community_id = ? WHERE id = ?",
                otherCommunity, uuid(FINANCE_A_ID)));
        assertEquals(403, authGet(finance, "/api/v1/bills").getStatus());
        assertEquals(403, authGet(finance, "/api/v1/bills/" + BILL_A).getStatus());
    }

    // ---------- 4. Payment ----------

    @Test
    void payment_registerAndGet_tenantB_returns404NoPaymentCreated() throws Exception {
        Auth finance = loginInternal("a-finance");

        // registerPayment 分配 Tenant B bill → 404，不产生 Payment
        int paymentsBefore = countPayments();
        assertNotFound(postJsonWithKey(finance, "/api/v1/payments",
                "{\"amount\":100,\"paidAt\":\"2026-04-01T09:00:00Z\",\"method\":\"CASH\","
                        + "\"allocations\":[{\"billId\":\"" + BILL_B + "\",\"amount\":100}]}",
                "sec-pay-b"),
                "registerPayment(B bill)");
        assertEquals(paymentsBefore, countPayments(), "跨 Tenant 缴费不得产生 Payment");

        // get Tenant B payment → 404
        assertNotFound(authGet(finance, "/api/v1/payments/" + PAYMENT_B), "getPayment(B)");
        assertBIdMatchesRandom(finance, "/api/v1/payments/" + PAYMENT_B, "GET");
    }

    // ---------- 5. Adjustment ----------

    @Test
    void adjustment_tenantB_returns404BalanceUnchanged(CapturedOutput output) throws Exception {
        Auth finance = loginInternal("a-finance");

        // 调整 Tenant B payment → 404，Tenant B 账单余额不变化
        double unpaidBefore = billUnpaidAmount(BILL_B);
        assertNotFound(postJsonWithKey(finance, "/api/v1/payments/" + PAYMENT_B + "/adjustments",
                "{\"type\":\"REVERSAL\",\"amount\":100,\"reason\":\"跨租户调整\"}", "sec-adj-b"),
                "adjustment(B payment)");
        assertEquals(unpaidBefore, billUnpaidAmount(BILL_B), "跨 Tenant 调整不得影响 Tenant B 账单余额");

        // 跨 Tenant 拒绝路径输出结构化安全日志（P005 line 179 / System Design §6.3）
        assertSecurityEventLog(output, FINANCE_A_ID, "payment", PAYMENT_B, "adjustment");
    }

    // ---------- 6. Cancel ----------

    @Test
    void cancelBill_tenantB_returns404StatusUnchanged() throws Exception {
        Auth finance = loginInternal("a-finance");

        // 取消前查询 BILL_B 状态与版本
        String statusBefore = billStatus(BILL_B);
        long versionBefore = billVersion(BILL_B);
        assertEquals("CONFIRMED_UNPAID", statusBefore, "BILL_B 取消前应为 CONFIRMED_UNPAID");

        // cancelBill 需要 Idempotency-Key + If-Match
        MockHttpServletResponse cancelResp = mockMvc.perform(post("/api/v1/bills/" + BILL_B + "/cancel")
                        .with(auth(finance))
                        .header("Idempotency-Key", "sec-cancel-b")
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"跨租户取消\"}"))
                .andReturn().getResponse();
        assertNotFound(cancelResp, "cancelBill(B)");

        // 与随机不存在 ID 响应逐字段一致
        MockHttpServletResponse randomResp = mockMvc.perform(post("/api/v1/bills/" + UUID.randomUUID() + "/cancel")
                        .with(auth(finance))
                        .header("Idempotency-Key", "sec-cancel-b-random")
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"跨租户取消\"}"))
                .andReturn().getResponse();
        JsonNode bBody = readJson(cancelResp);
        JsonNode randomBody = readJson(randomResp);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBody.get(field).asText(), randomBody.get(field).asText(),
                    "Tenant B cancel 与不存在 ID 响应必须逐字段一致：" + field);
        }

        // 取消后 BILL_B 状态与版本不变
        assertEquals(statusBefore, billStatus(BILL_B), "跨 Tenant 取消后 BILL_B 状态必须不变");
        assertEquals(versionBefore, billVersion(BILL_B), "跨 Tenant 取消后 BILL_B 版本必须不变");
    }

    // ---------- 7. Arrears/stats ----------

    @Test
    void arrearsAndStats_excludesTenantBData() throws Exception {
        Auth manager = loginInternal("a-manager");

        // listArrears 不返回 Tenant B 数据
        JsonNode arrears = json(mockMvc.perform(get("/api/v1/billing/arrears")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-12-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        for (JsonNode item : arrears.get("items")) {
            assertFalse(BILL_B.equals(item.get("billId").asText()),
                    "listArrears 不得返回 Tenant B 欠费");
        }

        // collection-rate 不计入 Tenant B 金额
        JsonNode stats = json(mockMvc.perform(get("/api/v1/billing/stats/collection-rate")
                        .param("periodStart", "2026-01-01").param("periodEnd", "2026-12-31")
                        .with(auth(manager)))
                .andExpect(status().isOk()).andReturn());
        // Tenant A 已确认金额 = 1000 + 450 = 1450（BILL_A + BILL_A2）
        assertEquals("1450", stats.get("confirmedAmount").asText(),
                "confirmedAmount 只计入 Tenant A 账单");
    }

    @Test
    void arrearsStageCountsAndNewFiltersKeepTenantScopeAndRoles() throws Exception {
        UUID otherCommunity = UUID.randomUUID();
        UUID otherBuilding = UUID.randomUUID();
        UUID otherUnit = UUID.randomUUID();
        UUID otherBill = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                otherCommunity, uuid(TENANT_A), "同租户其他小区", "INACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                otherBuilding, uuid(TENANT_A), otherCommunity, "隔离楼", "ISO");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                otherUnit, uuid(TENANT_A), otherCommunity, otherBuilding, "ISO-101", 60.00);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100,0,100,'2026-01-01'::date,'2026-01-31'::date,"
                        + "'2026-02-15'::date,'CONFIRMED_UNPAID',NOW(),0)",
                otherBill, uuid(TENANT_A), otherCommunity, otherUnit, "BILL-OTHER-COMMUNITY");
        for (String role : List.of("a-manager", "a-finance")) {
            Auth actor = loginInternal(role);
            JsonNode own = json(mockMvc.perform(get("/api/v1/billing/arrears")
                            .param("unitId", UNIT_A).param("feeType", "PROPERTY_FEE")
                            .param("minArrearsDays", "1").param("limit", "1")
                            .with(auth(actor)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(1, own.get("total").asLong());
            assertEquals(BILL_A, own.get("items").get(0).get("billId").asText());
            long stages = own.get("stageCounts").get("days1To6").asLong()
                    + own.get("stageCounts").get("days7To14").asLong()
                    + own.get("stageCounts").get("days15To29").asLong()
                    + own.get("stageCounts").get("days30Plus").asLong();
            assertEquals(1, stages);
            JsonNode foreign = json(mockMvc.perform(get("/api/v1/billing/arrears")
                            .param("unitId", UNIT_B).param("minArrearsDays", "1")
                            .with(auth(actor)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(0, foreign.get("total").asLong());
            assertEquals(0, foreign.get("items").size());
            for (String stage : List.of("days1To6", "days7To14", "days15To29", "days30Plus")) {
                assertEquals(0, foreign.get("stageCounts").get(stage).asLong());
            }
            JsonNode other = json(mockMvc.perform(get("/api/v1/billing/arrears")
                            .param("unitId", otherUnit.toString()).param("minArrearsDays", "1")
                            .with(auth(actor)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(0, other.get("total").asLong());
            for (String stage : List.of("days1To6", "days7To14", "days15To29", "days30Plus")) {
                assertEquals(0, other.get("stageCounts").get(stage).asLong());
            }
        }
        mockMvc.perform(get("/api/v1/billing/arrears").param("minArrearsDays", "1"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/billing/arrears").param("minArrearsDays", "1")
                        .with(auth(loginInternal("a-cs"))))
                .andExpect(status().isForbidden());
    }

    // ---------- 8. 业主账单（跨 Tenant） ----------

    @Test
    void ownerBill_crossTenant_returns403OrEmpty() throws Exception {
        Auth ownerA = loginOwner("13800000001");

        // Tenant A owner list 不出现 Tenant B bill
        JsonNode ownerList = json(mockMvc.perform(get("/api/v1/owner/bills").with(auth(ownerA)))
                .andExpect(status().isOk()).andReturn());
        for (JsonNode item : ownerList.get("items")) {
            assertFalse(BILL_B.equals(item.get("id").asText()),
                    "listOwnerBills 不得返回 Tenant B 账单");
        }

        // Tenant A owner get Tenant B bill → 403（ROLE-005 无权访问，不泄露存在性）
        MockHttpServletResponse bBillResp = mockMvc.perform(get("/api/v1/owner/bills/" + BILL_B)
                        .with(auth(ownerA))).andReturn().getResponse();
        assertEquals(403, bBillResp.getStatus(), "跨 Tenant 业主账单必须 403");
        JsonNode bBillBody = readJson(bBillResp);
        assertEquals("FORBIDDEN", bBillBody.get("code").asText());

        // 与随机 ID 响应逐字段一致
        MockHttpServletResponse randomResp = mockMvc.perform(get("/api/v1/owner/bills/" + UUID.randomUUID())
                        .with(auth(ownerA))).andReturn().getResponse();
        JsonNode randomBody = readJson(randomResp);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBillBody.get(field).asText(), randomBody.get(field).asText(),
                    "跨 Tenant 与不存在 ID 响应必须逐字段一致：" + field);
        }
    }

    // ---------- 9. 对象型 404/403 响应一致性 ----------

    @Test
    void billingObjectResponses_tenantBIdMatchesRandomId() throws Exception {
        Auth finance = loginInternal("a-finance");

        // charge_standard PUT（无单条 GET 端点，用 PUT 对比）
        MockHttpServletResponse csB = putJson(finance, "/api/v1/charge-standards/" + STANDARD_B,
                "{\"name\":\"X\",\"unitPrice\":9.99,\"billingPeriod\":\"MONTH\"}", "If-Match", "0");
        MockHttpServletResponse csRandom = putJson(finance, "/api/v1/charge-standards/" + UUID.randomUUID(),
                "{\"name\":\"X\",\"unitPrice\":9.99,\"billingPeriod\":\"MONTH\"}", "If-Match", "0");
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(readJson(csB).get(field).asText(), readJson(csRandom).get(field).asText(),
                    "charge_standard 越权与不存在必须逐字段一致：" + field);
        }
        // bill GET
        assertBIdMatchesRandom(finance, "/api/v1/bills/" + BILL_B, "GET");
        // payment GET
        assertBIdMatchesRandom(finance, "/api/v1/payments/" + PAYMENT_B, "GET");
        // owner bill GET（403）
        Auth ownerA = loginOwner("13800000001");
        MockHttpServletResponse bResp = mockMvc.perform(get("/api/v1/owner/bills/" + BILL_B)
                        .with(auth(ownerA))).andReturn().getResponse();
        MockHttpServletResponse randomResp = mockMvc.perform(get("/api/v1/owner/bills/" + UUID.randomUUID())
                        .with(auth(ownerA))).andReturn().getResponse();
        JsonNode bBody = readJson(bResp);
        JsonNode randomBody = readJson(randomResp);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBody.get(field).asText(), randomBody.get(field).asText(),
                    "ownerBill 跨 Tenant 与不存在 ID 必须逐字段一致：" + field);
        }
    }

    // ---------- 10. 安全日志（跨 Tenant 拒绝路径输出 security_event 结构化日志，P005 line 179） ----------

    /** 连续跨 Tenant 请求不串线：每条 security_event 携带各自真实 targetId。 */
    @Test
    void securityEvent_consecutiveRequests_doNotLeakContext(CapturedOutput output) throws Exception {
        Auth finance = loginInternal("a-finance");

        // 请求 1：GET Tenant B bill → targetId = BILL_B
        assertNotFound(authGet(finance, "/api/v1/bills/" + BILL_B), "getBill(B)");
        // 请求 2：GET Tenant B payment → targetId = PAYMENT_B
        assertNotFound(authGet(finance, "/api/v1/payments/" + PAYMENT_B), "getPayment(B)");

        // 断言：BILL_B 出现在 bill 类型日志中，PAYMENT_B 出现在 payment 类型日志中
        assertSecurityEventLog(output, FINANCE_A_ID, "bill", BILL_B, "get");
        assertSecurityEventLog(output, FINANCE_A_ID, "payment", PAYMENT_B, "get");

        // 反向断言：bill 日志不得出现 PAYMENT_B，payment 日志不得出现 BILL_B
        String logs = output.getOut();
        assertFalse(logs.contains("targetType=bill targetId=" + PAYMENT_B),
                "bill 类型日志不得携带 PAYMENT_B 的 targetId（串线）");
        assertFalse(logs.contains("targetType=payment targetId=" + BILL_B),
                "payment 类型日志不得携带 BILL_B 的 targetId（串线）");
    }

    // =====================================================================
    //  Item B: 业主安全测试（TEST-SEC-009）
    // =====================================================================

    /** 1. 主要缴费责任人：响应包含 paymentMethod、voucherReference、adjustmentNotes。 */
    @Test
    void ownerBill_primaryPayer_seesSensitiveFields() throws Exception {
        Auth primaryOwner = loginOwner("13800000001");
        JsonNode detail = json(mockMvc.perform(get("/api/v1/owner/bills/" + BILL_A)
                        .with(auth(primaryOwner)))
                .andExpect(status().isOk()).andReturn());

        assertTrue(detail.has("paymentMethod"), "主要责任人必须包含 paymentMethod");
        assertTrue(detail.has("voucherReference"), "主要责任人必须包含 voucherReference");
        assertTrue(detail.has("adjustmentNotes"), "主要责任人必须包含 adjustmentNotes");
    }

    /** 2. 同房屋非主要责任人：可看公共账单字段，JSON 中完全不包含敏感字段。 */
    @Test
    void ownerBill_secondaryPayer_sensitiveFieldsAbsent() throws Exception {
        Auth secondaryOwner = loginOwner("13800000010");
        JsonNode detail = json(mockMvc.perform(get("/api/v1/owner/bills/" + BILL_A)
                        .with(auth(secondaryOwner)))
                .andExpect(status().isOk()).andReturn());

        // 公共字段可见
        assertTrue(detail.has("id"));
        assertTrue(detail.has("feeType"));
        assertTrue(detail.has("amount"));
        assertTrue(detail.has("status"));

        // 敏感字段完全不包含（非 null 占位，是 JSON 中不存在）
        assertFalse(detail.has("paymentMethod"), "非责任人不得包含 paymentMethod");
        assertFalse(detail.has("voucherReference"), "非责任人不得包含 voucherReference");
        assertFalse(detail.has("adjustmentNotes"), "非责任人不得包含 adjustmentNotes");
    }

    /** 3. 非本人绑定房屋：getOwnerBill → 403 FORBIDDEN。 */
    @Test
    void ownerBill_nonBoundOwner_returns403() throws Exception {
        // OWNER_A 只绑定 UNIT_A，访问 UNIT_A2 的 BILL_A2 → 403
        Auth ownerA = loginOwner("13800000001");
        MockHttpServletResponse resp = mockMvc.perform(get("/api/v1/owner/bills/" + BILL_A2)
                        .with(auth(ownerA))).andReturn().getResponse();
        assertEquals(403, resp.getStatus(), "非绑定业主必须 403");
        assertEquals("FORBIDDEN", readJson(resp).get("code").asText());
    }

    /** 4. 跨 Tenant：getOwnerBill → 403，且不泄露存在性。 */
    @Test
    void ownerBill_crossTenant_403DoesNotLeakExistence(CapturedOutput output) throws Exception {
        Auth ownerA = loginOwner("13800000001");

        MockHttpServletResponse bResp = mockMvc.perform(get("/api/v1/owner/bills/" + BILL_B)
                        .with(auth(ownerA))).andReturn().getResponse();
        MockHttpServletResponse randomResp = mockMvc.perform(get("/api/v1/owner/bills/" + UUID.randomUUID())
                        .with(auth(ownerA))).andReturn().getResponse();

        JsonNode bBody = readJson(bResp);
        JsonNode randomBody = readJson(randomResp);
        assertEquals(403, bResp.getStatus());
        assertEquals(403, randomResp.getStatus());
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBody.get(field).asText(), randomBody.get(field).asText(),
                    "跨 Tenant 与不存在 ID 响应逐字段一致：" + field);
        }

        // 跨 Tenant 拒绝路径输出结构化安全日志（P005 line 179）
        assertSecurityEventLog(output, OWNER_A, "owner_bill", BILL_B, "get");
    }

    /**
     * 5. 切换主要缴费责任人：
     * 结束原 primary binding → 设另一 binding 为 primary →
     * 原责任人立即看不到敏感字段，新责任人立即可以看到。
     */
    @Test
    void ownerBill_switchPrimaryPayer_visibilityChangesImmediately() throws Exception {
        // 切换前：OWNER_A 是 UNIT_A 主要责任人
        Auth ownerA = loginOwner("13800000001");
        JsonNode beforeSwitch = json(mockMvc.perform(get("/api/v1/owner/bills/" + BILL_A)
                        .with(auth(ownerA)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(beforeSwitch.has("paymentMethod"), "切换前主要责任人应可见敏感字段");

        // 切换操作（通过 JdbcTemplate 模拟后端管理端操作）
        // 结束原 primary binding
        seed.update("UPDATE property_owner_binding SET is_primary_payer=FALSE, version=version+1"
                + " WHERE tenant_id=? AND unit_id=? AND owner_account_id=?",
                uuid(TENANT_A), uuid(UNIT_A), uuid(OWNER_A));
        // 设 OWNER_A2 为新 primary
        seed.update("UPDATE property_owner_binding SET is_primary_payer=TRUE, version=version+1"
                + " WHERE tenant_id=? AND unit_id=? AND owner_account_id=?",
                uuid(TENANT_A), uuid(UNIT_A), uuid(OWNER_A2));

        // 切换后：原责任人看不到敏感字段
        JsonNode afterSwitchA = json(mockMvc.perform(get("/api/v1/owner/bills/" + BILL_A)
                        .with(auth(ownerA)))
                .andExpect(status().isOk()).andReturn());
        assertFalse(afterSwitchA.has("paymentMethod"), "切换后原责任人不得包含 paymentMethod");
        assertFalse(afterSwitchA.has("voucherReference"), "切换后原责任人不得包含 voucherReference");
        assertFalse(afterSwitchA.has("adjustmentNotes"), "切换后原责任人不得包含 adjustmentNotes");

        // 切换后：新责任人可以看到敏感字段
        Auth ownerA2 = loginOwner("13800000010");
        JsonNode afterSwitchA2 = json(mockMvc.perform(get("/api/v1/owner/bills/" + BILL_A)
                        .with(auth(ownerA2)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(afterSwitchA2.has("paymentMethod"), "新责任人应包含 paymentMethod");
        assertTrue(afterSwitchA2.has("voucherReference"), "新责任人应包含 voucherReference");
        assertTrue(afterSwitchA2.has("adjustmentNotes"), "新责任人应包含 adjustmentNotes");
    }

    /** 6. listOwnerBills 只返回当前账号有效绑定房屋，精确断言总数与 ID。 */
    @Test
    void listOwnerBills_onlyReturnsBoundUnitBills() throws Exception {
        // OWNER_A 只绑定 UNIT_A → 应只看到 BILL_A，精确断言 total 和 items
        Auth ownerA = loginOwner("13800000001");
        JsonNode listA = json(mockMvc.perform(get("/api/v1/owner/bills").with(auth(ownerA)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, listA.get("total").asInt(), "OWNER_A total 应为 1");
        assertEquals(1, listA.get("items").size(), "OWNER_A items 应为 1");
        assertEquals(BILL_A, listA.get("items").get(0).get("id").asText(),
                "OWNER_A 唯一账单应为 BILL_A");

        // OWNER_A2 绑定 UNIT_A + UNIT_A2 → 应看到 BILL_A 和 BILL_A2
        Auth ownerA2 = loginOwner("13800000010");
        JsonNode listA2 = json(mockMvc.perform(get("/api/v1/owner/bills").with(auth(ownerA2)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, listA2.get("total").asInt(), "OWNER_A2 total 应为 2");
        assertEquals(2, listA2.get("items").size(), "OWNER_A2 items 应为 2");
        List<String> ids = listA2.get("items").values().stream()
                .map(n -> n.get("id").asText()).toList();
        assertTrue(ids.contains(BILL_A), "OWNER_A2 应包含 BILL_A");
        assertTrue(ids.contains(BILL_A2), "OWNER_A2 应包含 BILL_A2");
    }

    /** 7. listOwnerBills 不返回已终止绑定房屋的账单。 */
    @Test
    void listOwnerBills_excludesTerminatedBinding() throws Exception {
        // OWNER_A2 绑定 UNIT_A + UNIT_A2 → 看到 2 张账单
        Auth ownerA2 = loginOwner("13800000010");
        JsonNode before = json(mockMvc.perform(get("/api/v1/owner/bills").with(auth(ownerA2)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, before.get("total").asInt(), "终止前 OWNER_A2 应有 2 张账单");

        // 终止 OWNER_A2 对 UNIT_A 的绑定（effective_to 设为当前日期 = 已失效）
        seed.update("UPDATE property_owner_binding SET effective_to=CURRENT_DATE, terminated_reason='测试终止', version=version+1"
                + " WHERE tenant_id=? AND unit_id=? AND owner_account_id=?",
                uuid(TENANT_A), uuid(UNIT_A), uuid(OWNER_A2));

        // 终止后：OWNER_A2 只剩 UNIT_A2 绑定，只看 BILL_A2
        JsonNode after = json(mockMvc.perform(get("/api/v1/owner/bills").with(auth(ownerA2)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, after.get("total").asInt(), "终止后 OWNER_A2 total 应为 1");
        assertEquals(1, after.get("items").size(), "终止后 OWNER_A2 items 应为 1");
        assertEquals(BILL_A2, after.get("items").get(0).get("id").asText(),
                "终止后唯一账单应为 BILL_A2（UNIT_A2 绑定）");
    }

    // =====================================================================
    //  辅助方法
    // =====================================================================

    private void assertNotFound(MockHttpServletResponse response, String label) throws Exception {
        assertEquals(404, response.getStatus(), label + " 必须 404 NOT_FOUND");
        JsonNode body = readJson(response);
        assertEquals("NOT_FOUND", body.get("code").asText());
        assertEquals("urn:problem:not_found", body.get("type").asText());
    }

    /** 断言输出中包含精确匹配的 security_event 日志行。 */
    private void assertSecurityEventLog(CapturedOutput output, String operatorId,
                                        String targetType, String targetId, String action) {
        String expected = String.format("security_event operatorId=%s targetType=%s targetId=%s action=%s result=DENIED",
                operatorId, targetType, targetId, action);
        assertTrue(output.getOut().contains(expected),
                "安全日志必须包含精确匹配: " + expected);
    }

    /** 断言 Tenant B ID 与随机不存在 ID 的 Problem Details 逐字段一致。 */
    private void assertBIdMatchesRandom(Auth auth, String path, String method) throws Exception {
        MockHttpServletResponse bResp = doRequest(auth, path, method);
        MockHttpServletResponse randomResp = doRequest(auth, path.replace(
                path.substring(path.lastIndexOf('/') + 1), UUID.randomUUID().toString()), method);
        JsonNode bBody = readJson(bResp);
        JsonNode randomBody = readJson(randomResp);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBody.get(field).asText(), randomBody.get(field).asText(),
                    "Tenant B ID 与随机不存在 ID 响应必须逐字段一致：" + field);
        }
    }

    private MockHttpServletResponse doRequest(Auth auth, String path, String method) throws Exception {
        return switch (method) {
            case "GET" -> mockMvc.perform(get(path).with(auth(auth))).andReturn().getResponse();
            case "POST" -> mockMvc.perform(post(path).with(auth(auth))
                    .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
            default -> mockMvc.perform(get(path).with(auth(auth))).andReturn().getResponse();
        };
    }

    private void insertInternalAccount(String id, UUID tenantId, UUID communityId, String username, String role) {
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                uuid(id), tenantId, communityId, username, username, passwordEncoder.encode(FINANCE_PWD), "ACTIVE");
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), uuid(id), tenantId, role);
    }

    private void insertOwner(String ownerId, String contactId, UUID tenantId, UUID communityId, String name, String phone) {
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                uuid(contactId), tenantId, communityId, name, phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash) VALUES(?,?,?,?,?,?)",
                uuid(ownerId), tenantId, communityId, uuid(contactId), phone, passwordEncoder.encode(OWNER_PWD));
    }

    private MockHttpServletResponse authGet(Auth auth, String path) throws Exception {
        return mockMvc.perform(get(path).with(auth(auth))).andReturn().getResponse();
    }

    private MockHttpServletResponse postJson(Auth auth, String path, String body) throws Exception {
        return mockMvc.perform(post(path).with(auth(auth))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private MockHttpServletResponse postJsonWithKey(Auth auth, String path, String body, String key) throws Exception {
        return mockMvc.perform(post(path).with(auth(auth))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private MockHttpServletResponse postWithHeader(Auth auth, String path, String headerName, String headerValue) throws Exception {
        return mockMvc.perform(post(path).with(auth(auth))
                .header(headerName, headerValue)
                .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    }

    private MockHttpServletResponse putJson(Auth auth, String path, String body, String headerName, String headerValue) throws Exception {
        return mockMvc.perform(put(path).with(auth(auth))
                .header(headerName, headerValue)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private int countPayments() {
        return seed.queryForObject("SELECT count(*) FROM payment WHERE tenant_id=?", Integer.class, uuid(TENANT_A));
    }

    private double billUnpaidAmount(String billId) {
        return seed.queryForObject("SELECT unpaid_amount::double precision FROM bill WHERE id=?",
                Double.class, uuid(billId));
    }

    private String billStatus(String billId) {
        return seed.queryForObject("SELECT status FROM bill WHERE id=?", String.class, uuid(billId));
    }

    private long billVersion(String billId) {
        return seed.queryForObject("SELECT version FROM bill WHERE id=?", Long.class, uuid(billId));
    }

    private Auth loginInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + FINANCE_PWD + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + username);
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private Auth loginOwner(String phone) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\",\"password\":\"" + OWNER_PWD + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "业主登录必须成功: " + phone);
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(xsrf);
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

    private JsonNode readJson(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private static PGobject jsonb(String value) {
        try {
            PGobject obj = new PGobject();
            obj.setType("jsonb");
            obj.setValue(value);
            return obj;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static UUID uuid(String s) {
        return UUID.fromString(s);
    }

    @Test
    void billTrendIsolatesTenantsAndCommunitiesAcrossConsecutiveRequests() throws Exception {
        // 注入同 Tenant 的异 Community 行，独立于跨 Tenant 样本验证双域裁剪。
        seed.update("INSERT INTO payment(id,tenant_id,community_id,amount,paid_at,method) VALUES(?,?,?,?,?,?)",
                UUID.randomUUID(), uuid(TENANT_A), uuid(COMMUNITY_B), new java.math.BigDecimal("777"),
                java.sql.Timestamp.from(java.time.Instant.parse("2026-02-10T00:00:00Z")), "OTHER");
        seed.update("INSERT INTO payment_adjustment(id,tenant_id,community_id,payment_id,bill_id,type,amount,reason) VALUES(?,?,?,?,?,'REVERSAL',?,'异社区测试行')",
                UUID.randomUUID(), uuid(TENANT_A), uuid(COMMUNITY_B), uuid(PAYMENT_A), uuid(BILL_A),
                new java.math.BigDecimal("333"));
        Auth financeA = loginInternal("a-finance");
        Auth managerA = loginInternal("a-manager");
        for (Auth account : java.util.List.of(financeA, managerA, financeA)) {
            JsonNode result = json(mockMvc.perform(get("/api/v1/billing/stats/trend")
                            .param("startMonth","2026-02").param("endMonth","2026-02").with(auth(account)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals("500", result.get("totals").get("registeredAmount").asText());
            assertEquals("400", result.get("totals").get("netAmount").asText());
            assertEquals("0", result.get("channels").get(4).get("amounts").get("registeredAmount").asText());
        }
        mockMvc.perform(get("/api/v1/billing/stats/trend").with(auth(loginOwner("13800000001"))))
                .andExpect(status().isForbidden());
    }

    private record Auth(String session, String xsrf) {}
}
