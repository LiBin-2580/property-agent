package com.propertyagent.server.collection;

import com.propertyagent.server.collection.repository.CollectionTaskSearchRepository;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-COL-28：催缴数据 CSV 导出集成测试（MockMvc + 真实认证 + 真实 PostgreSQL + 真实审计写入）。
 *
 * <p>覆盖角色矩阵、可信 Tenant/Community 隔离、日期与枚举校验、31 自然日边界、
 * 10,000/10,001 上限、列白名单/手机号脱敏/提醒计数/稳定排序、操作审计、
 * 响应头与无留存、重复请求与失败路径（FR-COL-015、AC-056）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class CollectionTaskExportIntegrationTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID BUILDING_A = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT_A = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID UNIT_B = UUID.fromString("44444444-4444-4444-4444-444444444445");
    private static final UUID OWNER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OWNER2_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaab");
    private static final UUID CONTACT_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID CONTACT2_ID = UUID.fromString("77777777-7777-7777-7777-777777777778");
    private static final UUID OPERATOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant AS_OF = Instant.parse("2026-11-14T04:00:00Z");
    private static final Instant SEED_CREATED_AT = AS_OF.minusSeconds(60);
    private static final String EXPORT_BODY_TODAY = "{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-14\"}";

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
        registry.add("app.seed.tenant-id", () -> TENANT_A.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_A.toString());
    }

    @MockitoBean
    private MinioClient minioClient;

    @MockitoBean
    private CurrentActorService currentActorService;

    @MockitoBean
    private Clock clock;

    @MockitoSpyBean
    private AuditEventService auditEventService;

    @MockitoSpyBean
    private CollectionTaskSearchRepository searchRepositorySpy;

    @Autowired
    private MockMvc mockMvc;

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(AS_OF);
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(OPERATOR_ID, "测试财务", List.of("ROLE-003"))));
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE audit_event, collection_reminder, collection_task, bill,"
                + " property_owner_binding, owner_contact_unit, property_unit, building,"
                + " owner_account, owner_contact, role_assignment, internal_account,"
                + " spring_session_attributes, spring_session CASCADE");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B");

        // ── Tenant A：楼栋/房屋/业主 ──
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                BUILDING_A, TENANT_A, COMMUNITY_A, "A栋", "A01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT_A, TENANT_A, COMMUNITY_A, BUILDING_A, "A-101", 100.00);
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT_B, TENANT_A, COMMUNITY_A, BUILDING_A, "A-102", 89.50);
        insertOwner(OWNER_ID, CONTACT_ID, "张三", "13800000001");
        insertOwner(OWNER2_ID, CONTACT2_ID, "李四", "13900000002");
    }

    // ==================== 1. 角色矩阵 ====================

    @Test
    void export_role003_returnsCsv() throws Exception {
        UUID billId = seedBill("BILL-A-001", UNIT_A);
        UUID taskId = seedTask(billId, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        seedReminder(taskId, 1, "SENT", "13800000001-1");

        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");

        assertEquals(200, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertTrue(response.getHeader("Content-Disposition").contains("collection-tasks-"),
                "Content-Disposition 应包含 collection-tasks- 文件名");
        List<List<String>> rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(2, rows.size(), "表头 + 1 行数据");
        assertEquals(Set.of("taskId", "billNo", "feeType", "unitName", "ownerName", "ownerPhone",
                "taskStatus", "taskSource", "pausedReason", "currentStage", "unpaidAmount",
                "billDueDate", "reminderSentCount", "reminderFailedCount", "reminderRetryCount",
                "reminderSkippedCount", "reminderPendingCount", "taskCreatedAt"),
                new HashSet<>(rows.get(0)), "表头必须与 FR-COL-015 白名单一致");
        int taskIdIdx = rows.get(0).indexOf("taskId");
        int phoneIdx = rows.get(0).indexOf("ownerPhone");
        int sentIdx = rows.get(0).indexOf("reminderSentCount");
        assertEquals("138****0001", rows.get(1).get(phoneIdx), "业主手机号必须脱敏");
        assertEquals("1", rows.get(1).get(sentIdx), "提醒 SENT 计数与库内一致");
        assertTrue(rows.get(1).get(taskIdIdx).equalsIgnoreCase(taskId.toString()));
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8)
                .contains("13800000001"), "任何位置不得出现未脱敏手机号");
    }

    /**
     * AC-056 行序稳定（创建时间及 ID 倒序）+ m-1 提醒计数全状态 + m-2 短号码脱敏：
     * 任务 A/B 同秒创建（按 ID 倒序，B 的 UUID 字典序更大在前），C 更早创建（时间倒序排最后）；
     * A 上混布 SENT/FAILED/RETRY/SKIPPED（每任务每阶段仅一条，4 个阶段覆盖 4 种状态）；
     * D 为 10 位短号码业主任务（脱敏为四星占位）。
     */
    @Test
    void export_stableOrderingMixedReminderCountsAndShortPhone() throws Exception {
        UUID taskNewer = UUID.fromString("cccccccc-0002-0000-0000-000000000002");
        UUID taskNewerLowerId = UUID.fromString("cccccccc-0001-0000-0000-000000000001");
        UUID taskOlder = UUID.fromString("cccccccc-0000-0000-0000-000000000000");
        UUID taskShortPhone = UUID.fromString("cccccccc-0000-0000-0000-00000000000d");
        UUID billA = seedBill("BILL-A-010", UNIT_A);
        seedTaskWithId(taskNewer, billA, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        UUID billB = seedBill("BILL-A-011", UNIT_A);
        seedTaskWithId(taskNewerLowerId, billB, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        UUID billC = seedBill("BILL-A-012", UNIT_A);
        seedTaskWithId(taskOlder, billC, UNIT_A, OWNER_ID, "ACTIVE", 7, SEED_CREATED_AT.minusSeconds(3600));
        UUID billD = seedBill("BILL-A-013", UNIT_B);
        UUID ownerShort = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaac");
        UUID contactShort = UUID.fromString("77777777-7777-7777-7777-777777777779");
        insertOwner(ownerShort, contactShort, "短号", "1390000000");
        seedTaskWithId(taskShortPhone, billD, UNIT_B, ownerShort, "ACTIVE", 1, SEED_CREATED_AT);
        seedReminder(taskNewer, 1, "SENT", "mix-sent");
        seedReminder(taskNewer, 7, "FAILED", "mix-failed");
        seedReminder(taskNewer, 15, "RETRY", "mix-retry");
        seedReminder(taskNewer, 30, "SKIPPED", "mix-skipped");

        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");
        assertEquals(200, response.getStatus());
        List<List<String>> rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(5, rows.size(), "表头 + 4 行（A/B 同秒、C 更早、D 同秒）");
        int taskIdIdx = rows.get(0).indexOf("taskId");
        int sentIdx = rows.get(0).indexOf("reminderSentCount");
        int failedIdx = rows.get(0).indexOf("reminderFailedCount");
        int retryIdx = rows.get(0).indexOf("reminderRetryCount");
        int skippedIdx = rows.get(0).indexOf("reminderSkippedCount");
        int pendingIdx = rows.get(0).indexOf("reminderPendingCount");
        int phoneIdx = rows.get(0).indexOf("ownerPhone");
        // 行序：taskNewer（ID 较大）→ taskNewerLowerId（同秒 ID 较小）→ taskShortPhone（同秒）→ taskOlder（更早）
        assertEquals(taskNewer.toString(), rows.get(1).get(taskIdIdx));
        assertEquals(taskNewerLowerId.toString(), rows.get(2).get(taskIdIdx));
        assertEquals(taskShortPhone.toString(), rows.get(3).get(taskIdIdx));
        assertEquals(taskOlder.toString(), rows.get(4).get(taskIdIdx));
        // A 行的混合提醒计数与库内一致
        assertEquals("1", rows.get(1).get(sentIdx));
        assertEquals("1", rows.get(1).get(failedIdx));
        assertEquals("1", rows.get(1).get(retryIdx));
        assertEquals("1", rows.get(1).get(skippedIdx));
        assertEquals("0", rows.get(1).get(pendingIdx));
        // D 行 10 位短号码整体四星
        assertEquals("****", rows.get(3).get(phoneIdx), "短号码不得保留任何有效位");
    }

    @Test
    void export_role001And002_forbidden() throws Exception {
        assertForbidden("ROLE-001");
        assertForbidden("ROLE-002");
        assertForbidden("ROLE-004");
    }

    @Test
    void export_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/collection-tasks/export")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXPORT_BODY_TODAY)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void export_forbiddenRequest_writesNoExportAudit() throws Exception {
        performExport(EXPORT_BODY_TODAY, "ROLE-001");
        assertEquals(0L, countExportAudits(), "403 请求不应写导出审计");
    }

    // ==================== 2. 可信双域隔离 ====================

    @Test
    void export_crossTenantTask_invisible() throws Exception {
        seedTenantBTask("BILL-B-001", "10800000001");
        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");
        assertEquals(200, response.getStatus());
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("BILL-B-001"),
                "跨 Tenant/Community 的任务不可见");
        List<List<String>> rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(1, rows.size(), "仅表头");
    }

    /** m-3：同 Tenant 异 Community 的任务同样不可见（双域谓词 + FORCE RLS 双条件）。 */
    @Test
    void export_crossCommunitySameTenant_invisible() throws Exception {
        UUID communityOther = UUID.fromString("33333333-3333-3333-3333-333333333333");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE') ON CONFLICT DO NOTHING",
                communityOther, TENANT_A, "Other Community");
        UUID buildingOther = UUID.randomUUID();
        UUID unitOther = UUID.randomUUID();
        UUID contactOther = UUID.randomUUID();
        UUID ownerOther = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                buildingOther, TENANT_A, communityOther, "C栋", "C01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                unitOther, TENANT_A, communityOther, buildingOther, "C-101", 100.00);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contactOther, TENANT_A, communityOther, "赵六", "13700000003");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                        + " VALUES(?,?,?,?,?,?,?,0)",
                ownerOther, TENANT_A, communityOther, contactOther, "13700000003", "x", "ACTIVE");
        UUID billOther = UUID.randomUUID();
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100.00,0.00,100.00,'2026-01-01'::date,'2026-01-31'::date,"
                        + "'2026-11-10'::date,'CONFIRMED_UNPAID',NOW(),0)",
                billOther, TENANT_A, communityOther, unitOther, "BILL-C-001");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                        + "status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,1,'1',NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, communityOther, billOther, unitOther, ownerOther, "ACTIVE");
        seed.update("UPDATE collection_task SET created_at=?, updated_at=? WHERE tenant_id=? AND community_id=?",
                java.sql.Timestamp.from(SEED_CREATED_AT), java.sql.Timestamp.from(SEED_CREATED_AT),
                TENANT_A, communityOther);

        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");
        assertEquals(200, response.getStatus());
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("BILL-C-001"),
                "同 Tenant 异 Community 的任务不可见");
    }

    // ==================== 3. 日期与枚举校验 ====================

    @Test
    void export_missingDates_returns400() throws Exception {
        mockMvc.perform(exportRequest("{\"createdFrom\":\"2026-11-14\"}").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
        mockMvc.perform(exportRequest("{\"createdTo\":\"2026-11-14\"}").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_reversedDates_returns400() throws Exception {
        mockMvc.perform(exportRequest("{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-13\"}")
                        .with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_span32Days_returns400_span31Days_returns200() throws Exception {
        mockMvc.perform(exportRequest("{\"createdFrom\":\"2026-10-13\",\"createdTo\":\"2026-11-14\"}")
                        .with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
        MockHttpServletResponse response = performExport(
                "{\"createdFrom\":\"2026-10-15\",\"createdTo\":\"2026-11-14\"}", "ROLE-003");
        assertEquals(200, response.getStatus(), "含两端共 31 个自然日应允许");
    }

    @Test
    void export_futureToDate_returns400() throws Exception {
        mockMvc.perform(exportRequest("{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-15\"}")
                        .with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_invalidStatusOrStage_returns400() throws Exception {
        mockMvc.perform(exportRequest("{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-14\","
                        + "\"status\":\"WEIRD\"}").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS"));
        mockMvc.perform(exportRequest("{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-14\","
                        + "\"stage\":3}").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STAGE"));
    }

    // ==================== 4. 筛选语义 ====================

    @Test
    void export_stageAndStatusFilters_apply() throws Exception {
        UUID billA = seedBill("BILL-A-001", UNIT_A);
        seedTask(billA, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        UUID billB = seedBill("BILL-A-002", UNIT_B);
        seedTask(billB, UNIT_B, OWNER2_ID, "ACTIVE", 7, SEED_CREATED_AT);
        UUID billC = seedBill("BILL-A-003", UNIT_B);
        seedTask(billC, UNIT_B, OWNER2_ID, "COMPLETED", 1, SEED_CREATED_AT);

        // 默认 ACTIVE：不导出 COMPLETED
        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");
        List<List<String>> rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(3, rows.size(), "默认 ACTIVE 应含两条任务（表头 + 2）");
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("BILL-A-003"));

        // 显式 COMPLETED
        response = performExport(
                "{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-14\",\"status\":\"COMPLETED\"}",
                "ROLE-003");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("BILL-A-003"));

        // stage=7 只返回阶段 7
        response = performExport(
                "{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-14\",\"stage\":7}", "ROLE-003");
        rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(2, rows.size(), "stage=7 仅一条任务");
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("BILL-A-002"));
    }

    @Test
    void export_emptyResult_returnsHeaderOnly() throws Exception {
        MockHttpServletResponse response = performExport(
                "{\"createdFrom\":\"2026-11-01\",\"createdTo\":\"2026-11-02\"}", "ROLE-003");
        assertEquals(200, response.getStatus());
        List<List<String>> rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(1, rows.size(), "空结果仅表头");
    }

    // ==================== 5. 行上限 ====================

    @Test
    void export_10001Tasks_returns422WithoutPartialCsv() throws Exception {
        seedBulkTasks(10_001);
        MvcResult result = mockMvc.perform(exportRequest(EXPORT_BODY_TODAY).with(authenticatedUser("ROLE-003")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXPORT_LIMIT_EXCEEDED"))
                .andReturn();
        assertFalse(result.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("taskId"),
                "422 不得返回部分 CSV");
        assertEquals(1L, countExportAudits());
        assertEquals("REJECTED", singleExportAuditResult());
        assertEquals("10001", seed.queryForObject(
                "SELECT context->>'rowCount' FROM audit_event WHERE action='COLLECTION_TASKS_EXPORTED'",
                String.class));
    }

    @Test
    void export_10000Tasks_returnsCompleteCsv() throws Exception {
        // 恰好 10,000 行匹配（含 1 行 stage=7）→ 200 完整 CSV；与 422 用例共用无 stage 筛选。
        seedBulkTasks(10_000);
        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");
        assertEquals(200, response.getStatus());
        List<List<String>> rows = parseCsv(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(10_001, rows.size(), "表头 + 10,000 行");
    }

    // ==================== 6. 审计与失败路径 ====================

    @Test
    void export_auditSummary_keysAndNoUuidOrContentLeak() throws Exception {
        UUID filterUnit = UNIT_A;
        UUID billId = seedBill("BILL-A-001", UNIT_A);
        seedTask(billId, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        String body = "{\"createdFrom\":\"2026-11-14\",\"createdTo\":\"2026-11-14\"}";
        performExport(body, "ROLE-003");

        String context = seed.queryForObject(
                "SELECT context::text FROM audit_event WHERE action = 'COLLECTION_TASKS_EXPORTED'", String.class);
        List<String> keys = seed.queryForList(
                "SELECT jsonb_object_keys(context) FROM audit_event WHERE action = 'COLLECTION_TASKS_EXPORTED'",
                String.class);
        assertEquals(Set.of("createdFrom", "createdTo", "filterFields", "result", "rowCount"),
                new HashSet<>(keys), "context 只允许 createdFrom/createdTo/filterFields/result/rowCount");
        assertFalse(context.contains(filterUnit.toString()), "不得记录筛选 UUID 值");
        assertFalse(context.contains("BILL-A-001"), "不得记录导出行内容");
    }

    @Test
    void export_repeatRequest_reauditsEachAttempt() throws Exception {
        UUID billId = seedBill("BILL-A-001", UNIT_A);
        seedTask(billId, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        assertEquals(200, performExport(EXPORT_BODY_TODAY, "ROLE-003").getStatus());
        assertEquals(200, performExport(EXPORT_BODY_TODAY, "ROLE-003").getStatus());
        assertEquals(2L, countExportAudits(), "每次请求应重新鉴权、查询、生成并审计");
    }

    @Test
    void export_queryFailure_writesFailureAuditAndReturns500WithoutCsv() throws Exception {
        doThrow(new IllegalStateException("forced query failure"))
                .when(searchRepositorySpy).exportRows(any(), any(), any(), any(), any());

        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");

        assertEquals(500, response.getStatus());
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("taskId"),
                "查询失败不得返回部分 CSV");
        assertEquals(1L, countExportAudits());
        assertEquals("FAILURE", singleExportAuditResult());
    }

    @Test
    void export_auditWriteFailure_returns500WithoutCsv() throws Exception {
        UUID billId = seedBill("BILL-A-001", UNIT_A);
        seedTask(billId, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        doThrow(new IllegalStateException("forced audit failure"))
                .when(auditEventService).appendIsolated(any());

        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");

        assertEquals(500, response.getStatus());
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("taskId"),
                "审计写失败必须先于响应体提交并返回零 CSV 字节");
    }

    // ==================== 7. 公式注入 ====================

    @Test
    void export_formulaInjectionBillNo_isPrefixed() throws Exception {
        UUID billId = seedBill("=INJECT-1", UNIT_A);
        seedTask(billId, UNIT_A, OWNER_ID, "ACTIVE", 1, SEED_CREATED_AT);
        MockHttpServletResponse response = performExport(EXPORT_BODY_TODAY, "ROLE-003");
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("\"'=INJECT-1\""),
                "以 = 开头的账单编号须前缀单引号防公式注入");
    }

    // ==================== Helpers ====================

    private void assertForbidden(String role) throws Exception {
        mockMvc.perform(exportRequest(EXPORT_BODY_TODAY).with(authenticatedUser(role)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private MockHttpServletRequestBuilder exportRequest(String body) {
        return post("/api/v1/collection-tasks/export")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(csrf());
    }

    private MockHttpServletResponse performExport(String body, String... roles) throws Exception {
        MockHttpServletRequestBuilder request = exportRequest(body);
        if (roles.length > 0) {
            request = request.with(authenticatedUser(roles));
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        return result.getResponse();
    }

    private RequestPostProcessor authenticatedUser(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-finance", null,
                Arrays.stream(roles).map(r -> (GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_ID));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }

    private long countExportAudits() {
        Long count = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action = 'COLLECTION_TASKS_EXPORTED'", Long.class);
        return count == null ? 0 : count;
    }

    private String singleExportAuditResult() {
        return seed.queryForObject(
                "SELECT result FROM audit_event WHERE action = 'COLLECTION_TASKS_EXPORTED'", String.class);
    }

    private void insertOwner(UUID ownerId, UUID contactId, String name, String phone) {
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contactId, TENANT_A, COMMUNITY_A, name, phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                        + " VALUES(?,?,?,?,?,?,?,0)",
                ownerId, TENANT_A, COMMUNITY_A, contactId, phone, "x", "ACTIVE");
    }

    private UUID seedBill(String no, UUID unitId) {
        UUID billId = UUID.randomUUID();
        // uk_bill_active_period：同房屋同费用类型账期唯一，每份账单使用递增账期
        LocalDate periodStart = LocalDate.of(2026, 1, 1).plusDays(billPeriodCounter++);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000.00,0.00,1000.00,?::date,?::date,"
                        + "'2026-11-10'::date,'CONFIRMED_UNPAID',NOW(),0)",
                billId, TENANT_A, COMMUNITY_A, unitId, no, periodStart.toString(),
                periodStart.plusMonths(1).toString());
        return billId;
    }

    private int billPeriodCounter = 0;

    private UUID seedTask(UUID billId, UUID unitId, UUID ownerId, String status, Integer stage, Instant createdAt) {
        return seedTaskWithId(UUID.randomUUID(), billId, unitId, ownerId, status, stage, createdAt);
    }

    /** 指定任务 ID 的种子（排序断言需要可控 ID）。 */
    private UUID seedTaskWithId(UUID taskId, UUID billId, UUID unitId, UUID ownerId, String status,
                                Integer stage, Instant createdAt) {
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                        + "status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,1,NOW(),NOW())",
                taskId, TENANT_A, COMMUNITY_A, billId, unitId, ownerId, status, stage);
        seed.update("UPDATE collection_task SET created_at=?, updated_at=? WHERE id=?",
                java.sql.Timestamp.from(createdAt), java.sql.Timestamp.from(createdAt), taskId);
        return taskId;
    }

    private void seedReminder(UUID taskId, int stage, String status, String businessKey) {
        seed.update("INSERT INTO collection_reminder(id,tenant_id,community_id,collection_task_id,stage,"
                        + "template_id,content,status,channel,business_key,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'COL-TEST','测试催缴内容',?,'OWNER_WEB',?,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, taskId, stage, status, businessKey);
    }

    /** 批量种子：count 份账单 + 任务（stage=1），最后一份 stage=7（用于 10000/10001 边界）。 */
    private void seedBulkTasks(int count) {
        UUID ownerId = OWNER_ID;
        List<Object[]> bills = new ArrayList<>(count);
        List<Object[]> tasks = new ArrayList<>(count);
        List<UUID> billIds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            billIds.add(UUID.randomUUID());
        }
        for (int i = 0; i < count; i++) {
            LocalDate period = LocalDate.of(2020, 1, 1).plusDays(i);
            bills.add(new Object[] {
                    billIds.get(i), TENANT_A, COMMUNITY_A, UNIT_A, "BULK-" + String.format("%06d", i),
                    period.toString(), period.plusMonths(1).toString(), period.plusMonths(1).toString() });
        }
        seed.batchUpdate("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,"
                + "unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100.00,0.00,100.00,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)",
                bills);
        java.sql.Timestamp createdAt = java.sql.Timestamp.from(SEED_CREATED_AT);
        for (int i = 0; i < count; i++) {
            int stage = i == count - 1 ? 7 : 1;
            tasks.add(new Object[] {
                    UUID.randomUUID(), TENANT_A, COMMUNITY_A, billIds.get(i), UNIT_A, ownerId,
                    "ACTIVE", stage });
        }
        seed.batchUpdate("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                + "status,current_stage,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,'1',NOW(),NOW())",
                new ArrayList<>(tasks));
        // created_at 统一改到导出窗口内
        seed.update("UPDATE collection_task SET created_at=?, updated_at=? WHERE bill_id IN (SELECT id FROM bill WHERE no LIKE 'BULK-%')",
                createdAt, createdAt);
    }

    private void seedTenantBTask(String billNo, String phone) {
        UUID buildingB = UUID.randomUUID();
        UUID unitB = UUID.randomUUID();
        UUID contactB = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                buildingB, TENANT_B, COMMUNITY_B, "B栋", "B01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                unitB, TENANT_B, COMMUNITY_B, buildingB, "B-101", 100.00);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contactB, TENANT_B, COMMUNITY_B, "王五", phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                        + " VALUES(?,?,?,?,?,?,?,0)",
                ownerB, TENANT_B, COMMUNITY_B, contactB, phone, "x", "ACTIVE");
        UUID billB = UUID.randomUUID();
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100.00,0.00,100.00,'2026-01-01'::date,'2026-01-31'::date,"
                        + "'2026-11-10'::date,'CONFIRMED_UNPAID',NOW(),0)",
                billB, TENANT_B, COMMUNITY_B, unitB, billNo);
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                        + "status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,1,'1',NOW(),NOW())",
                UUID.randomUUID(), TENANT_B, COMMUNITY_B, billB, unitB, ownerB, "ACTIVE");
        seed.update("UPDATE collection_task SET created_at=?, updated_at=? WHERE tenant_id=?",
                java.sql.Timestamp.from(SEED_CREATED_AT), java.sql.Timestamp.from(SEED_CREATED_AT), TENANT_B);
    }

    /** 解析 CSV 响应体（BOM 已去除），返回全部行。 */
    private static List<List<String>> parseCsv(String raw) {
        String text = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                if (!row.isEmpty() || !cell.isEmpty()) {
                    row.add(cell.toString());
                    rows.add(row);
                    row = new ArrayList<>();
                    cell.setLength(0);
                }
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (!row.isEmpty() || !cell.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
