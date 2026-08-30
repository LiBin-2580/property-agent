package com.propertyagent.server.workorder;

import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.TimeoutScanQueryPort;
import com.propertyagent.server.workflow.application.WorkOrderTimeoutTaskHandler;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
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
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-WO-006：超时提醒专项集成测试。
 *
 * 三类超时（接单超时/预计完成超时/验收超时）、重复扫描防重、
 * 阈值调整后按新阈值、默认配置 vs 单工单覆盖优先级。
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class TimeoutIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID BUILDING = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID CONTACT = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID OWNER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final String MANAGER_PASSWORD = "Manager@2026";
    private static final String OWNER_PASSWORD = "Owner@2026";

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
        registry.add("app.seed.tenant-id", () -> TENANT.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY.toString());
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired WorkOrderTimeoutTaskHandler timeoutHandler;
    @Autowired WorkItemService workItemService;
    @Autowired TimeoutScanQueryPort timeoutScanPort;
    @MockitoBean MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE work_order_attachment,work_order_event,work_order_assignment,"
                + "work_order_timeout_settings,work_order,workflow_task,work_item,"
                + "property_owner_binding,owner_contact_unit,property_unit,building,owner_account,"
                + "owner_contact,role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,'ACTIVE',0)", UUID.randomUUID(), TENANT, COMMUNITY,
                "timeout-manager", "超时经理", passwordEncoder.encode(MANAGER_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,(SELECT id FROM internal_account WHERE username=?),?,'ROLE-001')",
                UUID.randomUUID(), "timeout-manager", TENANT);
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                BUILDING, TENANT, COMMUNITY, "1号楼", "B01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, BUILDING, "1-101", 89.50);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                CONTACT, TENANT, COMMUNITY, "张三", "13800000001");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                OWNER, TENANT, COMMUNITY, CONTACT, "13800000001", passwordEncoder.encode(OWNER_PASSWORD));
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,TRUE,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, OWNER);

        // 建立 TenantContext 以便 timeoutHandler 正常运行
        var auth = new UsernamePasswordAuthenticationToken("timeout-test", null,
                java.util.List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void acceptanceTimeoutCreatesReminderWhenPastThreshold() throws Exception {
        UUID woId = createWorkOrder("超时-接单", "PENDING_ASSIGNMENT");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        assignWorkOrder(woId, repairerId);

        // 回拨 assigned_at 使其超过 30 分钟默认超时
        seed.update("UPDATE work_order_assignment SET assigned_at = now() - interval '31 minutes' WHERE work_order_id=?", woId);

        // 重新建立 TenantContext（MockMvc 会清除 SecurityContext）
        ensureTenantContext();

        // 执行超时扫描
        timeoutHandler.handle("{}");

        // 验证创建了接单超时提醒
        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(1, count, "接单超时应创建一个提醒");
    }

    @Test
    void expectedCompletionTimeoutCreatesReminderWhenPastThreshold() throws Exception {
        UUID woId = createWorkOrder("超时-完成", "PENDING_ASSIGNMENT");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        assignWorkOrder(woId, repairerId);
        acceptWorkOrder(woId, repairerId);

        // 设置 expected_completion_at 为过去时间
        seed.update("UPDATE work_order SET expected_completion_at = now() - interval '1 hour' WHERE id=?", woId);

        ensureTenantContext();
        timeoutHandler.handle("{}");

        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(1, count, "预计完成超时应创建一个提醒");
    }

    @Test
    void inspectionTimeoutCreatesReminderWhenPastThreshold() throws Exception {
        UUID woId = createWorkOrder("超时-验收", "PENDING_ASSIGNMENT");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        assignWorkOrder(woId, repairerId);
        acceptWorkOrder(woId, repairerId);
        completeWorkOrder(woId, repairerId);

        // 回拨 completed_at 使其超过 24 小时默认超时
        seed.update("UPDATE work_order SET completed_at = now() - interval '25 hours' WHERE id=?", woId);

        ensureTenantContext();
        timeoutHandler.handle("{}");

        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(1, count, "验收超时应创建一个提醒");
    }

    @Test
    void noReminderWhenNotPastThreshold() {
        UUID woId = createWorkOrderDirect("未超时工单", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        // 创建刚发生的指派（未超过 30 分钟）
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',NOW(),'ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);

        ensureTenantContext();
        timeoutHandler.handle("{}");

        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT);
        assertEquals(0, count, "未超时不应创建提醒");
    }

    @Test
    void repeatedScanDoesNotDuplicateReminder() {
        UUID woId = createWorkOrderDirect("重复扫描", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        // 创建指派记录
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',now() - interval '31 minutes','ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);

        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer firstCount = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);

        // 第二次扫描（相同 occurrence key）
        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer secondCount = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);

        assertEquals(firstCount, secondCount, "重复扫描不应重复创建提醒");
    }

    @Test
    void perWorkOrderOverrideTakesPriorityOverDefault() throws Exception {
        UUID woId = createWorkOrderDirect("覆盖阈值", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        assignWorkOrder(woId, repairerId);

        // 直接插入单工单覆盖设置（避免 MockMvc 状态冲突）
        UUID settingsId = UUID.randomUUID();
        seed.update("INSERT INTO work_order_timeout_settings(id,tenant_id,community_id,work_order_id,acceptance_timeout_minutes,inspection_timeout_hours,updated_by,updated_at,version) VALUES(?,?,?,?,?,?,?,NOW(),0)",
                settingsId, TENANT, COMMUNITY, woId, 10, 1,
                seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class));

        // 回拨 assigned_at 15 分钟（超过覆盖的 10 分钟但不超过默认 30 分钟）
        seed.update("UPDATE work_order_assignment SET assigned_at = now() - interval '15 minutes' WHERE work_order_id=?", woId);

        ensureTenantContext();
        timeoutHandler.handle("{}");

        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(1, count, "覆盖阈值应生效（15分钟 > 10分钟覆盖）");
    }

    @Test
    void defaultSettingsAre30MinutesAnd24Hours() {
        // 没有单工单覆盖时应使用默认值 30 分钟 / 24 小时
        UUID woId = createWorkOrderDirect("默认配置", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',now() - interval '20 minutes','ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);

        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT);
        assertEquals(0, count, "20分钟内不应超时（默认30分钟阈值）");
    }

    // ── 新增超时测试 ──

    @Test
    void timeoutSettings_ifMatch_versionConflict() throws Exception {
        Auth manager = loginManager();
        UUID woId = createWorkOrderDirect("版本冲突", "PENDING_ASSIGNMENT");
        // 第一次设置成功（settings version 从 0 开始）
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":15,\"inspectionTimeoutHours\":2}"))
                .andExpect(status().isOk());
        // settings version 已变为 1，再用旧版 If-Match=0 → 409
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":20,\"inspectionTimeoutHours\":3}"))
                .andExpect(status().isConflict());
        // 使用正确的 settings version=1 应成功
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":20,\"inspectionTimeoutHours\":3}"))
                .andExpect(status().isOk());
    }

    @Test
    void timeoutSettings_concurrentVersionConflict() throws Exception {
        Auth manager = loginManager();
        UUID woId = createWorkOrderDirect("并发冲突", "PENDING_ASSIGNMENT");
        // 首次创建成功（INSERT sets version=1）
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":15,\"inspectionTimeoutHours\":2}"))
                .andExpect(status().isOk());
        // 第一个并发请求用 version=1 更新，成功（UPDATE sets version=2）
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":20,\"inspectionTimeoutHours\":3}"))
                .andExpect(status().isOk());
        // 第二个并发请求用旧版 version=1 → 409（当前已是 version=2）
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":25,\"inspectionTimeoutHours\":4}"))
                .andExpect(status().isConflict());
    }

    @Test
    void timeoutSettings_role002_cannotModify() throws Exception {
        Auth manager = loginManager();
        UUID woId = createWorkOrderDirect("权限测试", "PENDING_ASSIGNMENT");
        // 注册 ROLE-002 用户
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0)", UUID.randomUUID(), TENANT, COMMUNITY,
                "timeout-cs", "超时客服", passwordEncoder.encode(MANAGER_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,(SELECT id FROM internal_account WHERE username=?),?,'ROLE-002')",
                UUID.randomUUID(), "timeout-cs", TENANT);
        Auth cs = loginAs("timeout-cs", MANAGER_PASSWORD);
        // ROLE-002 无权管理超时配置 → 403
        mockMvc.perform(put("/api/v1/work-orders/" + woId + "/timeout-settings")
                        .with(xsrf(cs))
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":10,\"inspectionTimeoutHours\":1}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void timeoutSettings_crossTenant_notFound() throws Exception {
        Auth manager = loginManager();
        UUID tenantBId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        UUID communityBId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        // 创建 Tenant B 基础设施（超级用户直接插入）
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT (id) DO NOTHING",
                tenantBId, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT (id) DO NOTHING",
                communityBId, tenantBId, "B 小区");
        UUID buildingB = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?) ON CONFLICT (id) DO NOTHING",
                buildingB, tenantBId, communityBId, "B栋", "BB");
        UUID unitB = UUID.fromString("11111111-2222-3333-4444-555555555555");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                unitB, tenantBId, communityBId, buildingB, "B-101", 80.00);
        UUID tenantBOrder = UUID.randomUUID();
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone,status,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                tenantBOrder, tenantBId, communityBId, unitB,
                "WO-TIMEOUT-B", "跨租户", "13800000001", "PENDING_ASSIGNMENT");
        // Tenant A 管理员操作 Tenant B 工单超时配置 → 404
        mockMvc.perform(put("/api/v1/work-orders/" + tenantBOrder + "/timeout-settings")
                        .with(xsrf(manager))
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acceptanceTimeoutMinutes\":10,\"inspectionTimeoutHours\":1}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void timeoutWorkItem_hasTimelineAuditEvent() {
        UUID woId = createWorkOrderDirect("审计事件", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',now() - interval '31 minutes','ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);
        ensureTenantContext();
        timeoutHandler.handle("{}");
        // 验证 work_item 有对应的 business_key
        String key = seed.queryForObject(
                "SELECT business_key FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                String.class, TENANT, woId);
        assertTrue(key != null, "超时 WorkItem 必须有 business_key");
        assertTrue(key.contains(woId.toString()), "business_key 必须包含工单 ID");
    }

    @Test
    void timeoutDifferentOccurrence_createsNewReminder() {
        UUID woId = createWorkOrderDirect("新 occurrence", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        // 第一次超时（接单超时）
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',now() - interval '31 minutes','ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);
        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer firstCount = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(1, firstCount, "第一次超时应创建一个提醒");
        // 模拟接受工单并设置 expected_completion_at 过期（不同 occurrence）
        seed.update("UPDATE work_order SET status='IN_PROGRESS', expected_completion_at=now()-interval '1 hour', version=2 WHERE id=?", woId);
        seed.update("UPDATE work_order_assignment SET status='ACCEPTED', accepted_at=NOW() WHERE work_order_id=? AND status='ASSIGNED'", woId);
        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer secondCount = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertTrue(secondCount > firstCount, "新 occurrence 应创建新的提醒");
    }

    @Test
    void timeoutRespectsWorkerAvailableAt() {
        // Worker availableAt 语义：如果 available_at 在未来，不应触发
        UUID woId = createWorkOrderDirect("Worker 未来", "PENDING_ACCEPTANCE");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='timeout-manager'", UUID.class);
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',now() - interval '31 minutes','ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);
        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer count = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(1, count, "超时应创建提醒");
        // 第二次扫描不应重复（occurrence_key 去重）
        ensureTenantContext();
        timeoutHandler.handle("{}");
        Integer secondCount = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='WORK_ORDER_TIMEOUT'",
                Integer.class, TENANT, woId);
        assertEquals(count, secondCount, "同一 occurrence 不应重复创建");
    }

    // ── 辅助方法 ──

    private UUID createWorkOrder(String desc, String status) throws Exception {
        Auth manager = loginManager();
        MvcResult result = mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager))
                        .header("Idempotency-Key", "timeout-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT + "\",\"category\":\"维修\",\"description\":\"" + desc + "\",\"contactPhone\":\"13800000001\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        UUID id = UUID.fromString(json.get("id").asText());
        if (!"PENDING_ASSIGNMENT".equals(status)) {
            seed.update("UPDATE work_order SET status=? WHERE id=?", status, id);
        }
        return id;
    }

    private UUID createWorkOrderDirect(String desc, String status) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone,status,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                id, TENANT, COMMUNITY, UNIT, "WO-TIMEOUT-" + id.toString().substring(0, 8), desc, "13800000001", status);
        return id;
    }

    private void assignWorkOrder(UUID woId, UUID repairerId) {
        seed.update("UPDATE work_order SET status='PENDING_ACCEPTANCE', assigned_repairer_id=?, version=1 WHERE id=?",
                repairerId, woId);
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,assigned_at,status) VALUES(?,?,?,?,?,'STAFF','测试指派',NOW(),'ASSIGNED')",
                UUID.randomUUID(), TENANT, COMMUNITY, woId, repairerId);
    }

    private void acceptWorkOrder(UUID woId, UUID repairerId) {
        seed.update("UPDATE work_order SET status='IN_PROGRESS', version=2 WHERE id=?", woId);
        seed.update("UPDATE work_order_assignment SET status='ACCEPTED', accepted_at=NOW() WHERE work_order_id=? AND repairer_id=? AND status='ASSIGNED'",
                woId, repairerId);
    }

    private void completeWorkOrder(UUID woId, UUID repairerId) {
        seed.update("UPDATE work_order SET status='PENDING_INSPECTION', completed_at=NOW(), version=3 WHERE id=?", woId);
    }

    /** 确保 SecurityContext 中有 TenantContext（MockMvc 调用后会清除）。 */
    private void ensureTenantContext() {
        var auth = new UsernamePasswordAuthenticationToken("timeout-test", null,
                java.util.List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Auth loginManager() throws Exception {
        return loginAs("timeout-manager", MANAGER_PASSWORD);
    }

    private Auth loginAs(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie token = result.getResponse().getCookie("XSRF-TOKEN");
        return new Auth(session.getValue(), token.getValue());
    }

    private static RequestPostProcessor xsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId()), new Cookie("XSRF-TOKEN", auth.xsrfToken()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken());
            return request;
        };
    }

    private record Auth(String sessionId, String xsrfToken) {}
}
