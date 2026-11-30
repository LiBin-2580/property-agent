package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.customerservice.api.ConversationProcessingStateUpdater;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderCreatedEvent;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * TEST-AGT-E2E：M5 端到端工具链路 + 触发链路测试。
 *
 * <p>测试完整成功路径：工单创建 → Agent Run 登记 → 工具调用链路。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AgentToolE2EIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT_ID.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_ID.toString());
    }

    @MockitoBean
    private MinioClient minioClient;

    @MockitoSpyBean
    private ConversationProcessingStateUpdater conversationStateUpdater;

    @Autowired
    private AgentRunContextResolver contextResolver;

    @Autowired
    private AgentRunRegistrationService agentRunRegistrationService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ServiceAuthSigner serviceAuthSigner;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private JdbcTemplate appJdbc;

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID BUILDING_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID TENANT_B = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID COMMUNITY_B = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    private static final AtomicInteger COLLECTION_PERIOD_SEQUENCE = new AtomicInteger();

    private JdbcTemplate seed;

    private JdbcTemplate seed() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        return seed;
    }

    private UUID repairerId;
    private UUID agentRunId;

    @BeforeEach
    void setUp() {
        // SecurityContext（work_item 表有 RLS）
        var auth = new UsernamePasswordAuthenticationToken("test-user", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(TENANT_ID, COMMUNITY_ID, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // Register WORK_ORDER Agent Run
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_WORK_ORDER,
                "agent-run-v1", Map.of("test", true),
                "test-e2e-" + UUID.randomUUID(), "test-correlation-" + UUID.randomUUID());
        agentRunId = run.getAgentRunId();

        // Seed building + unit
        seed().update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)"
                        + " ON CONFLICT (id) DO NOTHING",
                BUILDING_ID, TENANT_ID, COMMUNITY_ID, "测试楼", "T01");
        seed().update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                        + " VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                UNIT_ID, TENANT_ID, COMMUNITY_ID, BUILDING_ID, "T-101", 80.00);

        // Seed repairer (internal account + ROLE-004)
        repairerId = UUID.randomUUID();
        seed().update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,"
                        + "password_hash,status,version) VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0)"
                        + " ON CONFLICT (id) DO NOTHING",
                repairerId, TENANT_ID, COMMUNITY_ID, "repairer-e2e-" + System.nanoTime(), "张师傅");
        seed().update("INSERT INTO role_assignment(id,account_id,tenant_id,role)"
                        + " VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                UUID.randomUUID(), repairerId, TENANT_ID, "ROLE-004");
    }

    // ==================== Helper methods ====================

    private UUID seedWorkOrder(String status, String riskLevel) {
        UUID workOrderId = UUID.randomUUID();
        seed().update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,description,"
                        + "contact_phone,status,risk_level,version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                workOrderId, TENANT_ID, COMMUNITY_ID, UNIT_ID,
                "WO-E2E-" + workOrderId.toString().substring(0, 16), "维修", "测试工单描述", "13800000001",
                status, riskLevel);
        return workOrderId;
    }

    private void configureRepairSkill(String skill, boolean onDuty, int maxActiveOrders) {
        seed().update("""
                INSERT INTO repairer_skill_profile
                    (tenant_id, community_id, account_id, primary_skill, on_duty, max_active_orders)
                VALUES (?, ?, ?, ?, ?, ?)
                """, TENANT_ID, COMMUNITY_ID, repairerId, skill, onDuty, maxActiveOrders);
    }

    private UUID registerWorkOrderAgentRun(String tag, UUID workOrderId) {
        return agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_WORK_ORDER,
                "agent-run-v1", Map.of("workOrderId", workOrderId.toString()),
                "test-e2e-" + tag + ":" + UUID.randomUUID(), null).getAgentRunId();
    }

    private MvcResult signedPost(String path, String body, UUID runId) throws Exception {
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bodyBytes);
        return mockMvc.perform(
                post(path)
                        .header("X-Agent-Run-Id", runId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .contentType("application/json")
                        .content(bodyBytes))
                .andReturn();
    }

    private MvcResult signedPost(String path, String body, UUID runId, String idempotencyKey) throws Exception {
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bodyBytes);
        var builder = post(path)
                .header("X-Agent-Run-Id", runId.toString())
                .header("X-Service-Id", headers.get("X-Service-Id"))
                .header("X-Timestamp", headers.get("X-Timestamp"))
                .header("X-Nonce", headers.get("X-Nonce"))
                .header("X-Body-Hash", headers.get("X-Body-Hash"))
                .header("Authorization", headers.get("Authorization"))
                .contentType("application/json")
                .content(bodyBytes);
        if (idempotencyKey != null) {
            builder = builder.header("Idempotency-Key", idempotencyKey);
        }
        return mockMvc.perform(builder).andReturn();
    }

    private Integer getWorkOrderVersion(UUID workOrderId) {
        return seed().queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
    }

    // ==================== Task 4: 合法签名 HTTP 成功链路测试 ====================

    @Test
    @Order(1)
    void queryWorkOrderContext_success_returnsStatusRiskLevelCandidates() throws Exception {
        // Given: PENDING_ASSIGNMENT 工单 + 维修人员
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        UUID runId = registerWorkOrderAgentRun("qctx", workOrderId);
        configureRepairSkill("APPLIANCE", true, 3);

        String body = "{\"workOrderId\":\"" + workOrderId + "\"}";
        MvcResult result = signedPost("/internal/agent-tools/query-work-order-context", body, runId);

        assertEquals(200, result.getResponse().getStatus(), "query-work-order-context 应返回 200");

        String response = result.getResponse().getContentAsString();
        assertTrue(response.contains("\"status\""), "响应应包含 status");
        assertTrue(response.contains("\"riskLevel\""), "响应应包含 riskLevel");
        assertTrue(response.contains("\"version\""), "响应应包含 version");
        assertTrue(response.contains("\"validCandidates\""), "响应应包含 validCandidates");
        assertTrue(response.contains("\"rejectedRepairerIds\""), "响应应包含 rejectedRepairerIds");
        assertTrue(response.contains(repairerId.toString()), "维修人员应出现在候选列表中");
    }

    @Test
    @Order(2)
    void classifyWorkOrder_success_classifiedAtNotNull_versionIncremented() throws Exception {
        // Given: PENDING_ASSIGNMENT 工单
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        Integer beforeVersion = getWorkOrderVersion(workOrderId);
        UUID runId = registerWorkOrderAgentRun("classify", workOrderId);

        String body = String.format(
                "{\"workOrderId\":\"%s\",\"category\":\"水管维修\",\"riskLevel\":\"NORMAL\","
                        + "\"recommendedRepairerId\":\"%s\",\"recommendationReason\":\"唯一候选\","
                        + "\"confidence\":0.95,\"targetVersion\":%d}",
                workOrderId, repairerId, beforeVersion);

        MvcResult result = signedPost("/internal/agent-tools/classify-work-order", body, runId, "idem-classify-" + workOrderId);

        assertEquals(200, result.getResponse().getStatus(), "classify-work-order 应返回 200");

        String response = result.getResponse().getContentAsString();
        assertTrue(response.contains("EXECUTED"), "分类应成功");

        // 验证 classified_at 非空
        Object classifiedAt = seed().queryForObject(
                "SELECT classified_at FROM work_order WHERE id=?", Object.class, workOrderId);
        assertNotNull(classifiedAt, "classified_at 应非空");

        // 验证版本递增
        Integer afterVersion = getWorkOrderVersion(workOrderId);
        assertTrue(afterVersion > beforeVersion, "版本应递增: " + beforeVersion + " -> " + afterVersion);
    }

    @Test
    @Order(3)
    void autoAssignWorkOrder_success_singleCandidate_assignsCorrectly() throws Exception {
        // Given: 先创建工单并分类为 NORMAL + 唯一候选
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");

        // 先分类（设置 riskLevel=NORMAL + recommendedRepairerId + classified_at）
        Integer v0 = getWorkOrderVersion(workOrderId);
        UUID classifyRunId = registerWorkOrderAgentRun("pre-classify", workOrderId);
        String classifyBody = String.format(
                "{\"workOrderId\":\"%s\",\"category\":\"PLUMBING\",\"riskLevel\":\"NORMAL\","
                        + "\"recommendedRepairerId\":\"%s\",\"recommendationReason\":\"唯一\","
                        + "\"confidence\":0.95,\"targetVersion\":%d}",
                workOrderId, repairerId, v0);
        signedPost("/internal/agent-tools/classify-work-order", classifyBody, classifyRunId, "idem-pre-classify-" + workOrderId);

        // 同小区其它在岗或未配置的维修人员不能阻塞唯一的主专长人选。
        configureRepairSkill("PLUMBING", true, 3);

        // auto-assign
        Integer v1 = getWorkOrderVersion(workOrderId);
        UUID assignRunId = registerWorkOrderAgentRun("assign", workOrderId);
        String assignBody = String.format(
                "{\"workOrderId\":\"%s\",\"repairerId\":\"%s\","
                        + "\"reason\":\"唯一候选自动派单\",\"targetVersion\":%d}",
                workOrderId, repairerId, v1);

        MvcResult result = signedPost("/internal/agent-tools/auto-assign-work-order", assignBody, assignRunId, "idem-assign-" + workOrderId);

        assertEquals(200, result.getResponse().getStatus(), "auto-assign-work-order 应返回 200");

        String response = result.getResponse().getContentAsString();
        assertTrue(response.contains("EXECUTED"), "自动派单应成功");

        // 验证工单状态变为 PENDING_ACCEPTANCE
        String status = seed().queryForObject(
                "SELECT status FROM work_order WHERE id=?", String.class, workOrderId);
        assertEquals("PENDING_ACCEPTANCE", status, "工单应进入 PENDING_ACCEPTANCE");

        // 验证 assigned_repairer_id 正确
        UUID assignedRepairer = seed().queryForObject(
                "SELECT assigned_repairer_id FROM work_order WHERE id=?", UUID.class, workOrderId);
        assertEquals(repairerId, assignedRepairer, "assigned_repairer_id 应为推荐维修人员");
    }

    @Test
    void lackOfMatchingSkillRoutesNormalOrderToApproval() throws Exception {
        UUID order = seedClassifiedOrder("DECORATION");
        MvcResult assign = assignClassifiedOrder(order);
        assertEquals(409, assign.getResponse().getStatus());

        String body = """
                {"actionType":"WORK_ORDER_ASSIGNMENT","targetType":"workOrder","targetId":"%s",
                 "reason":"当前没有匹配维修技能","targetVersion":"%d"}
                """.formatted(order, getWorkOrderVersion(order));
        MvcResult approval = signedPost("/internal/agent-tools/request-approval", body,
                registerWorkOrderAgentRun("skill-approval", order), "approve-skill-" + order);
        assertEquals(200, approval.getResponse().getStatus());
        assertTrue(approval.getResponse().getContentAsString().contains("PENDING_APPROVAL"));
        assertNull(seed().queryForObject("SELECT assigned_repairer_id FROM work_order WHERE id=?", UUID.class, order));
    }

    @Test
    void twoAutomaticAssignmentsCannotExceedOneAvailableSlot() throws Exception {
        configureRepairSkill("ELECTRICAL", true, 1);
        UUID firstOrder = seedClassifiedOrder("ELECTRICAL");
        UUID secondOrder = seedClassifiedOrder("ELECTRICAL");
        var start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return assignClassifiedOrder(firstOrder).getResponse().getStatus();
            });
            var second = workers.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return assignClassifiedOrder(secondOrder).getResponse().getStatus();
            });
            start.countDown();
            assertEquals(List.of(200, 409),
                    List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))
                            .stream().sorted().toList());
        } finally {
            workers.shutdownNow();
        }
        assertEquals(1, seed().queryForObject("""
                SELECT count(*) FROM work_order WHERE assigned_repairer_id=?
                  AND status IN ('PENDING_ACCEPTANCE', 'IN_PROGRESS')
                """, Integer.class, repairerId));
    }

    @Test
    void automaticAssignmentWaitsForAccountDisableAndRechecksEligibility() throws Exception {
        configureRepairSkill("LOCK_HARDWARE", true, 1);
        UUID order = seedClassifiedOrder("LOCK_HARDWARE");
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (var change = seed().getDataSource().getConnection()) {
            change.setAutoCommit(false);
            int writerPid;
            try (var pidQuery = change.prepareStatement("SELECT pg_backend_pid()");
                 var rows = pidQuery.executeQuery()) {
                assertTrue(rows.next());
                writerPid = rows.getInt(1);
            }
            try (var update = change.prepareStatement("UPDATE internal_account SET status='DISABLED' WHERE id=?")) {
                update.setObject(1, repairerId);
                assertEquals(1, update.executeUpdate());
            }

            var assignment = worker.submit(() -> assignClassifiedOrder(order));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            boolean waiting;
            do {
                waiting = Boolean.TRUE.equals(seed().queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, writerPid));
                if (!waiting) Thread.sleep(25);
            } while (!waiting && !assignment.isDone() && System.nanoTime() < deadline);
            assertTrue(waiting, "自动派单应等待维修账号状态写入释放行锁");
            change.commit();
            assertEquals(409, assignment.get(15, TimeUnit.SECONDS).getResponse().getStatus());
        } finally {
            worker.shutdownNow();
        }
        assertNull(seed().queryForObject("SELECT assigned_repairer_id FROM work_order WHERE id=?", UUID.class, order));
    }

    private UUID seedClassifiedOrder(String skill) {
        UUID order = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        seed().update("""
                UPDATE work_order SET category=?, recommended_repairer_id=?, classified_at=now(),
                    classification_confidence=0.95 WHERE id=?
                """, skill, repairerId, order);
        return order;
    }

    private MvcResult assignClassifiedOrder(UUID order) throws Exception {
        String body = """
                {"workOrderId":"%s","repairerId":"%s","reason":"主专长匹配","targetVersion":%d}
                """.formatted(order, repairerId, getWorkOrderVersion(order));
        return signedPost("/internal/agent-tools/auto-assign-work-order", body,
                registerWorkOrderAgentRun("skill-assign", order), "assign-skill-" + order);
    }

    @Test
    @Order(4)
    void requestApproval_emergency_success_returnsPendingApproval() throws Exception {
        // Given: 分类为 EMERGENCY 的工单
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        Integer v0 = getWorkOrderVersion(workOrderId);

        // 分类为 EMERGENCY
        UUID classifyRunId = registerWorkOrderAgentRun("pre-emergency", workOrderId);
        String classifyBody = String.format(
                "{\"workOrderId\":\"%s\",\"category\":\"紧急\",\"riskLevel\":\"EMERGENCY\","
                        + "\"recommendationReason\":\"紧急工单\",\"confidence\":0.90,\"targetVersion\":%d}",
                workOrderId, v0);
        signedPost("/internal/agent-tools/classify-work-order", classifyBody, classifyRunId, "idem-pre-emergency-" + workOrderId);

        // request-approval
        Integer v1 = getWorkOrderVersion(workOrderId);
        UUID approvalRunId = registerWorkOrderAgentRun("approval", workOrderId);
        String approvalBody = String.format(
                "{\"actionType\":\"WORK_ORDER_ASSIGNMENT\",\"targetType\":\"workOrder\","
                        + "\"targetId\":\"%s\",\"reason\":\"EMERGENCY 紧急审批\","
                        + "\"targetVersion\":\"%d\"}",
                workOrderId, v1);

        MvcResult result = signedPost("/internal/agent-tools/request-approval", approvalBody, approvalRunId, "idem-approval-" + workOrderId);

        assertEquals(200, result.getResponse().getStatus(), "request-approval 应返回 200");

        String response = result.getResponse().getContentAsString();
        assertTrue(response.contains("PENDING_APPROVAL"), "应返回 PENDING_APPROVAL");
        assertTrue(response.contains("approvalRequestId"), "应返回 approvalRequestId");
        assertEquals(1, seed().queryForObject(
                "SELECT count(*) FROM work_order_event WHERE work_order_id=? AND action='APPROVAL_REQUESTED'"
                        + " AND approval_request_id IS NOT NULL AND actor_type='AGENT'",
                Integer.class, workOrderId),
                "Agent 的 L2 决策必须进入工单时间线供详情页展示");

        // 验证无派单副作用：工单仍为 PENDING_ASSIGNMENT
        String status = seed().queryForObject(
                "SELECT status FROM work_order WHERE id=?", String.class, workOrderId);
        assertEquals("PENDING_ASSIGNMENT", status, "EMERGENCY 审批不应产生派单副作用");
    }

    @Test
    @Order(5)
    void requestApproval_l3Risk_returns409StateConflict() throws Exception {
        // Given: L3 高风险工单
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        Integer v0 = getWorkOrderVersion(workOrderId);

        // 分类为 L3_RISK
        UUID classifyRunId = registerWorkOrderAgentRun("pre-l3", workOrderId);
        String classifyBody = String.format(
                "{\"workOrderId\":\"%s\",\"category\":\"燃气\",\"riskLevel\":\"L3_RISK\","
                        + "\"l3Reason\":\"燃气泄漏高风险\",\"confidence\":0.99,\"targetVersion\":%d}",
                workOrderId, v0);
        signedPost("/internal/agent-tools/classify-work-order", classifyBody, classifyRunId, "idem-pre-l3-" + workOrderId);

        // request-approval 应失败
        Integer v1 = getWorkOrderVersion(workOrderId);
        UUID l3RunId = registerWorkOrderAgentRun("l3", workOrderId);
        String approvalBody = String.format(
                "{\"actionType\":\"WORK_ORDER_ASSIGNMENT\",\"targetType\":\"workOrder\","
                        + "\"targetId\":\"%s\",\"reason\":\"L3 尝试审批\","
                        + "\"targetVersion\":\"%d\"}",
                workOrderId, v1);

        MvcResult result = signedPost("/internal/agent-tools/request-approval", approvalBody, l3RunId, "idem-l3-" + workOrderId);

        // requestApprovalForWorkOrder 验证 RISK_EMERGENCY，L3_RISK 应该抛 STATE_CONFLICT
        assertTrue(result.getResponse().getStatus() >= 400,
                "L3 工单 request-approval 应返回错误状态码");

        String response = result.getResponse().getContentAsString();
        assertTrue(response.contains("STATE_CONFLICT") || response.contains("409"),
                "应返回 STATE_CONFLICT: " + response);
    }

    @Test
    @Order(6)
    void crossTenant_workOrderNotFound_returns404() throws Exception {
        // Given: Tenant B 的 Agent Run
        UUID agentRunBId = UUID.randomUUID();
        seed().update("INSERT INTO tenant(id,name,status) VALUES(?,?,?) ON CONFLICT (id) DO NOTHING",
                TENANT_B, "Tenant B Test", "ACTIVE");
        seed().update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT (id) DO NOTHING",
                COMMUNITY_B, TENANT_B, "Tenant B Community", "ACTIVE");
        seed().update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                        + "payload_version,payload,registration_key) VALUES(?,?,?,?,?,'QUEUED','v1','{}'::jsonb,?)",
                UUID.randomUUID(), TENANT_B, COMMUNITY_B, agentRunBId, "WORK_ORDER",
                "test-cross-tenant-e2e:" + agentRunBId);

        // 查询 Tenant A 的工单
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        String body = "{\"workOrderId\":\"" + workOrderId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/query-work-order-context", body, agentRunBId);

        // 跨 Tenant：工单属于 Tenant A，Agent Run 属于 Tenant B → 404
        assertEquals(404, result.getResponse().getStatus(),
                "跨 Tenant 查询应返回精确 404 NOT_FOUND");

        String response = result.getResponse().getContentAsString();
        assertTrue(response.contains("NOT_FOUND") || response.contains("工单不存在"),
                "错误应包含 NOT_FOUND: " + response);
    }

    // ==================== Task 5: 端到端触发测试 ====================
    // @TransactionalEventListener(BEFORE_COMMIT) 只在事务提交时触发，
    // @Transactional 测试方法总是回滚，所以用 TransactionTemplate 显式提交验证。

    @Test
    @Order(10)
    void workOrderCreatedEvent_producesExactlyOneAgentRun() {
        UUID workOrderId = UUID.randomUUID();
        String no = "WO-TRIGGER-" + System.currentTimeMillis();
        String regKey = "work-order:" + workOrderId + ":created";

        // 需要事务提交才能触发 @TransactionalEventListener(BEFORE_COMMIT)
        new org.springframework.transaction.support.TransactionTemplate(
                org.springframework.transaction.support.TransactionSynchronizationManager
                        .isSynchronizationActive()
                        ? null
                        : new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                                appJdbc.getDataSource()))
                .executeWithoutResult(status -> {
                    eventPublisher.publishEvent(new WorkOrderCreatedEvent(
                            TENANT_ID, COMMUNITY_ID, workOrderId, no));
                });

        // 验证（事务已提交，用 seed 直接查）
        Integer count = seed().queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id=? AND agent_type='WORK_ORDER'"
                        + " AND registration_key=?",
                Integer.class, TENANT_ID, regKey);
        assertEquals(1, count, "应产生恰好 1 个 WORK_ORDER AgentRun");
    }

    @Test
    @Order(11)
    void workOrderCreatedEvent_payloadContainsWorkOrderId() {
        UUID workOrderId = UUID.randomUUID();
        String no = "WO-PAYLOAD-" + System.currentTimeMillis();
        String regKey = "work-order:" + workOrderId + ":created";

        new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                        appJdbc.getDataSource()))
                .executeWithoutResult(status -> {
                    eventPublisher.publishEvent(new WorkOrderCreatedEvent(
                            TENANT_ID, COMMUNITY_ID, workOrderId, no));
                });

        String payload = seed().queryForObject(
                "SELECT payload::text FROM agent_run WHERE tenant_id=? AND registration_key=?",
                String.class, TENANT_ID, regKey);
        assertNotNull(payload, "payload 不应为空");
        assertTrue(payload.contains(workOrderId.toString()),
                "payload 应包含 workOrderId: " + payload);
    }

    @Test
    @Order(12)
    void workOrderCreatedEvent_idempotent_sameWorkOrderOneRun() {
        UUID workOrderId = UUID.randomUUID();
        String no = "WO-IDEMP-" + System.currentTimeMillis();
        String regKey = "work-order:" + workOrderId + ":created";

        new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                        appJdbc.getDataSource()))
                .executeWithoutResult(status -> {
                    eventPublisher.publishEvent(new WorkOrderCreatedEvent(
                            TENANT_ID, COMMUNITY_ID, workOrderId, no));
                    eventPublisher.publishEvent(new WorkOrderCreatedEvent(
                            TENANT_ID, COMMUNITY_ID, workOrderId, no));
                });

        Integer count = seed().queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id=? AND registration_key=?",
                Integer.class, TENANT_ID, regKey);
        assertEquals(1, count, "幂等：重复发布只产生 1 个 Run");
    }

    @Test
    @Order(13)
    @Transactional
    void workOrderAgentRun_resolvesToWorkOrderContext() {
        // 直接注册 AgentRun（不依赖事件）
        UUID workOrderId = UUID.randomUUID();
        String registrationKey = "work-order:" + workOrderId + ":created";
        AgentRun existing = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_WORK_ORDER,
                "agent-run-v1", Map.of("workOrderId", workOrderId.toString()),
                registrationKey, null);

        ToolContext ctx = contextResolver.resolve(existing.getAgentRunId().toString());

        assertNotNull(ctx, "应能解析 AgentRun 上下文");
        assertEquals(TENANT_ID, ctx.tenantId(), "tenantId 应匹配");
        assertEquals(COMMUNITY_ID, ctx.communityId(), "communityId 应匹配");
        assertEquals("WORK_ORDER", ctx.agentType(), "agentType 应为 WORK_ORDER");
    }

    @Test
    @Order(14)
    @Transactional
    void workOrderAgentRun_dispatcherRoutesToWorkOrderGraph() {
        UUID workOrderId = UUID.randomUUID();
        String registrationKey = "work-order:" + workOrderId + ":created";
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_WORK_ORDER,
                "agent-run-v1", Map.of("workOrderId", workOrderId.toString()),
                registrationKey, null);

        ToolContext ctx = contextResolver.resolve(run.getAgentRunId().toString());
        assertEquals("WORK_ORDER", ctx.agentType(), "AgentRun 类型应为 WORK_ORDER");
    }

    @Test
    void customerServiceHandoff_createsOneTrustedCollectionRun() throws Exception {
        seedCollectionTask("ACTIVE", 0); // 建立合法 owner/unit FK 夹具
        UUID conversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        AgentRun parent = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1", Map.of(
                        "conversationId", conversationId.toString(),
                        "messageId", messageId.toString(),
                        "content", "我承诺按期缴纳物业费",
                        "senderType", "OWNER",
                        "channel", "OWNER_WEB"),
                "handoff-parent:" + messageId, "corr-handoff");
        String body = "{\"conversationId\":\"" + conversationId
                + "\",\"messageId\":\"" + messageId + "\"}";

        MvcResult first = signedPost("/internal/agent-tools/handoff-collection", body,
                parent.getAgentRunId(), "handoff-idem-" + messageId);
        MvcResult replay = signedPost("/internal/agent-tools/handoff-collection", body,
                parent.getAgentRunId(), "handoff-idem-" + messageId);

        assertEquals(200, first.getResponse().getStatus(), first.getResponse().getContentAsString());
        assertEquals(200, replay.getResponse().getStatus(), replay.getResponse().getContentAsString());
        assertEquals(1, seed().queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id=? AND agent_type='COLLECTION'"
                        + " AND registration_key=?", Integer.class, TENANT_ID,
                "handoff:" + parent.getAgentRunId() + ":COLLECTION"));
        Map<String, Object> child = seed().queryForMap(
                "SELECT agent_run_id,agent_type,payload::text FROM agent_run WHERE tenant_id=?"
                        + " AND agent_type='COLLECTION' AND registration_key=?",
                TENANT_ID, "handoff:" + parent.getAgentRunId() + ":COLLECTION");
        assertEquals("COLLECTION", child.get("agent_type"));
        assertTrue(String.valueOf(child.get("payload")).contains(messageId.toString()));
        assertTrue(String.valueOf(child.get("payload")).contains(parent.getAgentRunId().toString()));
        ToolContext childContext = contextResolver.resolve(child.get("agent_run_id").toString());
        assertEquals("COLLECTION", childContext.agentType());
    }

    @Test
    void customerServiceHandoff_rejectsPayloadMismatchWithoutChildRun() throws Exception {
        seedCollectionTask("ACTIVE", 0); // 建立合法 owner/unit FK 夹具
        UUID conversationId = UUID.randomUUID();
        UUID requestedConversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                requestedConversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        AgentRun parent = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1", Map.of(
                        "conversationId", conversationId.toString(),
                        "messageId", messageId.toString()),
                "handoff-mismatch-parent:" + messageId, null);
        String body = "{\"conversationId\":\"" + requestedConversationId
                + "\",\"messageId\":\"" + messageId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/handoff-collection", body,
                parent.getAgentRunId(), "handoff-mismatch-" + messageId);

        assertEquals(409, result.getResponse().getStatus());
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id=? AND agent_type='COLLECTION'"
                        + " AND registration_key=?", Integer.class, TENANT_ID,
                "handoff:" + parent.getAgentRunId() + ":COLLECTION"));
    }

    @Test
    void customerServiceHandoff_rejectsHumanTakeoverWithoutChildRun() throws Exception {
        seedCollectionTask("ACTIVE", 0); // 建立合法 owner/unit FK 夹具
        UUID conversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','HUMAN_TAKEOVER',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        AgentRun parent = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1", Map.of(
                        "conversationId", conversationId.toString(),
                        "messageId", messageId.toString()),
                "handoff-takeover-parent:" + messageId, null);
        String body = "{\"conversationId\":\"" + conversationId
                + "\",\"messageId\":\"" + messageId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/handoff-collection", body,
                parent.getAgentRunId(), "handoff-takeover-" + messageId);

        assertEquals(409, result.getResponse().getStatus());
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id=? AND agent_type='COLLECTION'"
                        + " AND registration_key=?", Integer.class, TENANT_ID,
                "handoff:" + parent.getAgentRunId() + ":COLLECTION"));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID,
                "agent-tool:handoff-collection:handoff-takeover-" + messageId));
    }

    // ==================== Collection E2E ====================

    private UUID seedCollectionTask(String status, int stage) {
        UUID taskId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID contactId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

        // Seed contact (FK dependency for owner_account)
        seed().update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version)"
                        + " VALUES(?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                contactId, TENANT_ID, COMMUNITY_ID, "E2E业主", "13800000099");

        seed().update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,"
                        + "password_hash,status,version) VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0)"
                        + " ON CONFLICT (id) DO NOTHING",
                ownerId, TENANT_ID, COMMUNITY_ID, contactId, "13800000099");

        // 同一测试容器中每次使用不同月份，避免随机 UUID hash 碰撞账期唯一约束。
        LocalDate periodStart = LocalDate.of(2018, 1, 1)
                .plusMonths(COLLECTION_PERIOD_SEQUENCE.getAndIncrement());
        LocalDate periodEnd = periodStart.withDayOfMonth(28);
        seed().update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,"
                        + "paid_amount,unpaid_amount,period_start,period_end,due_date,status,"
                        + "confirmed_at,version) VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,"
                        + "?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)",
                billId, TENANT_ID, COMMUNITY_ID, UNIT_ID, "BILL-E2E-" + billId.toString().substring(0, 8),
                periodStart.toString(), periodEnd.toString(), "2019-12-15");

        seed().update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,"
                        + "owner_account_id,status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,1,NOW(),NOW())",
                taskId, TENANT_ID, COMMUNITY_ID, billId, UNIT_ID, ownerId, status, stage);

        seed().update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,"
                        + "owner_account_id,is_primary_payer,effective_from,version)"
                        + " VALUES(?,?,?,?,?,true,?::date,0) ON CONFLICT DO NOTHING",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, UNIT_ID, ownerId, "2024-01-01");
        return taskId;
    }

    private UUID registerCollectionAgentRun() {
        UUID runId = UUID.randomUUID();
        seed().update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                        + "payload_version,payload,registration_key) VALUES(?,?,?,?,?,'QUEUED','v1','{}'::jsonb,?)",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, runId, "COLLECTION",
                "test-collection-e2e:" + runId);
        return runId;
    }

    @Test
    void collection_queryContext_returnsRealTasksAndDisputes() throws Exception {
        UUID taskId = seedCollectionTask("ACTIVE", 1);
        String billNo = seed().queryForObject(
                "SELECT b.no FROM bill b JOIN collection_task t ON t.bill_id=b.id WHERE t.id=?",
                String.class, taskId);
        seed().update("INSERT INTO collection_reminder(id,tenant_id,community_id,collection_task_id,"
                        + "stage,template_id,content,status,channel,business_key,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'COL_REMIND_V1_D1','测试提醒','SENT','OWNER_WEB',?,NOW(),NOW())",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, taskId, 1,
                "col-e2e-biz-" + taskId);

        UUID convId = UUID.randomUUID();
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                convId, TENANT_ID, COMMUNITY_ID,
                UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"), UNIT_ID);

        UUID runId = registerCollectionAgentRun();
        String body = "{\"conversationId\":\"" + convId + "\"}";
        MvcResult result = signedPost("/internal/agent-tools/query-context", body, runId);
        assertEquals(200, result.getResponse().getStatus(),
                "query-context 应返回 200: " + result.getResponse().getContentAsString());

        String content = result.getResponse().getContentAsString();
        assertTrue(content.contains("activeTasks"), "响应应包含 activeTasks");
        assertTrue(content.contains(taskId.toString()), "响应应包含 taskId");
        assertTrue(content.contains(billNo), "账单摘要应包含 billNo 供原始消息精确绑定");
    }

    @Test
    void queryContext_returnsBoundedRecentMessagesExcludingCurrentTrigger() throws Exception {
        seedCollectionTask("ACTIVE", 0); // 建立合法 owner/unit FK 夹具
        UUID conversationId = UUID.randomUUID();
        UUID otherConversationId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW()),"
                        + "(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID,
                otherConversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        UUID currentMessageId = null;
        for (int i = 0; i < 12; i++) {
            UUID messageId = UUID.randomUUID();
            if (i == 11) currentMessageId = messageId;
            String content = i == 10 ? "x".repeat(600) : "history-message-" + i;
            seed().update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,"
                            + "sender_name,channel,content,created_at) VALUES(?,?,?,?,"
                            + "'OWNER','测试业主','OWNER_WEB',?,NOW() + (? * INTERVAL '1 second'))",
                    messageId, TENANT_ID, COMMUNITY_ID, conversationId, content, i);
        }
        seed().update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,"
                        + "sender_name,channel,content,created_at) VALUES(?,?,?,?,"
                        + "'OWNER','测试业主','OWNER_WEB','other-conversation-secret',NOW())",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, otherConversationId);

        UUID runId = registerCollectionAgentRun();
        String body = String.format(
                "{\"conversationId\":\"%s\",\"currentMessageId\":\"%s\"}",
                conversationId, currentMessageId);
        MvcResult result = signedPost("/internal/agent-tools/query-context", body, runId);

        assertEquals(200, result.getResponse().getStatus());
        tools.jackson.databind.JsonNode recent = new tools.jackson.databind.ObjectMapper()
                .readTree(result.getResponse().getContentAsString()).get("recentMessages");
        assertNotNull(recent);
        assertEquals(10, recent.size(), "历史消息最多返回 10 条");
        assertTrue(recent.toString().contains("history-message-1"), "应保留最近十条中的最早一条");
        assertFalse(recent.toString().contains("history-message-0"), "最旧消息应被裁剪");
        assertFalse(recent.toString().contains(currentMessageId.toString()), "必须排除当前触发消息");
        assertFalse(recent.toString().contains("other-conversation-secret"), "不得泄露其他对话消息");
        assertEquals(500, recent.get(9).get("content").asText().length(), "单条内容最多 500 字符");
    }

    @Test
    void queryContext_crossTenantConversationReturns404WithoutMessageLeak() throws Exception {
        UUID contactId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        seed().update("INSERT INTO tenant(id,name,status) VALUES(?,?,'ACTIVE') ON CONFLICT DO NOTHING",
                TENANT_B, "Tenant B");
        seed().update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'ACTIVE')"
                        + " ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Tenant B Community");
        seed().update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version)"
                        + " VALUES(?,?,?,?,?,0)",
                contactId, TENANT_B, COMMUNITY_B, "Tenant B Owner", "13900000001");
        seed().update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,"
                        + "password_hash,status,version) VALUES(?,?,?,?,?,'hash','ACTIVE',0)",
                ownerId, TENANT_B, COMMUNITY_B, contactId, "13900000001");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                conversationId, TENANT_B, COMMUNITY_B, ownerId);
        seed().update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,"
                        + "sender_name,channel,content,created_at) VALUES(?,?,?,?,"
                        + "'OWNER','Tenant B Owner','OWNER_WEB','tenant-b-secret',NOW())",
                UUID.randomUUID(), TENANT_B, COMMUNITY_B, conversationId);

        UUID runId = registerAgentRun("CUSTOMER_SERVICE", "context-cross-tenant");
        MvcResult result = signedPost("/internal/agent-tools/query-context",
                "{\"conversationId\":\"" + conversationId + "\"}", runId);

        assertEquals(404, result.getResponse().getStatus());
        assertFalse(result.getResponse().getContentAsString().contains("tenant-b-secret"),
                "跨 Tenant 响应不得泄露消息内容");
    }

    @Test
    void collection_recordPaymentPromise_e2e() throws Exception {
        UUID taskId = seedCollectionTask("ACTIVE", 0);
        UUID billId = seed().queryForObject(
                "SELECT bill_id FROM collection_task WHERE id=?", UUID.class, taskId);
        UUID conversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_COLLECTION,
                "agent-run-v1", Map.of(
                        "conversationId", conversationId.toString(),
                        "messageId", messageId.toString()),
                "collection-promise-parent:" + messageId, null);
        String body = String.format(
                "{\"conversationId\":\"%s\",\"messageId\":\"%s\",\"unitId\":\"%s\","
                        + "\"billId\":\"%s\",\"promisedDate\":\"2099-12-31\",\"amount\":500.00}",
                conversationId, messageId, UNIT_ID, billId);
        MvcResult result = signedPost("/internal/agent-tools/record-payment-promise", body,
                run.getAgentRunId(),
                "idem-promise-e2e-" + UUID.randomUUID());
        assertEquals(200, result.getResponse().getStatus(),
                "record-payment-promise 应返回 200: " + result.getResponse().getContentAsString());

        // Verify DB
        Integer count = seed().queryForObject(
                "SELECT count(*) FROM payment_promise WHERE bill_id=? AND tenant_id=?",
                Integer.class, billId, TENANT_ID);
        assertEquals(1, count, "DB 中应有一条承诺");
    }

    @Test
    void collection_recordPaymentPromise_rejectsHumanTakeoverWithoutPromise() throws Exception {
        UUID taskId = seedCollectionTask("ACTIVE", 0);
        UUID billId = seed().queryForObject(
                "SELECT bill_id FROM collection_task WHERE id=?", UUID.class, taskId);
        UUID conversationId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','HUMAN_TAKEOVER',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        UUID runId = registerCollectionAgentRun();
        String body = String.format(
                "{\"conversationId\":\"%s\",\"messageId\":\"%s\",\"unitId\":\"%s\","
                        + "\"billId\":\"%s\",\"promisedDate\":\"2099-12-31\",\"amount\":500.00}",
                conversationId, messageId, UNIT_ID, billId);

        MvcResult result = signedPost("/internal/agent-tools/record-payment-promise", body, runId,
                "idem-promise-takeover-" + messageId);

        assertEquals(409, result.getResponse().getStatus());
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM payment_promise WHERE bill_id=?", Integer.class, billId));
    }

    @Test
    void collection_recordPaymentPromise_rejectsRunSourceMismatchWithoutPromise() throws Exception {
        UUID taskId = seedCollectionTask("ACTIVE", 0);
        UUID billId = seed().queryForObject(
                "SELECT bill_id FROM collection_task WHERE id=?", UUID.class, taskId);
        UUID conversationId = UUID.randomUUID();
        UUID originalMessageId = UUID.randomUUID();
        UUID mismatchedMessageId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID);
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_COLLECTION,
                "agent-run-v1", Map.of(
                        "conversationId", conversationId.toString(),
                        "messageId", originalMessageId.toString()),
                "collection-source-parent:" + originalMessageId, null);
        String body = String.format(
                "{\"conversationId\":\"%s\",\"messageId\":\"%s\",\"unitId\":\"%s\","
                        + "\"billId\":\"%s\",\"promisedDate\":\"2099-12-31\",\"amount\":500.00}",
                conversationId, mismatchedMessageId, UNIT_ID, billId);
        String idempotencyKey = "idem-promise-source-mismatch-" + mismatchedMessageId;

        MvcResult result = signedPost("/internal/agent-tools/record-payment-promise", body,
                run.getAgentRunId(), idempotencyKey);

        assertEquals(409, result.getResponse().getStatus());
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM payment_promise WHERE bill_id=?", Integer.class, billId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID,
                "agent-tool:record-payment-promise:" + idempotencyKey));
    }

    // ==================== M8-1b HTTP 边界测试 ====================

    /**
     * 通过 raw SQL 查询 audit_event，避免 MyBatis-Plus uuid=varchar 类型不匹配。
     */
    private List<Map<String, Object>> queryAuditEventsByActor(UUID agentRunId, String action) {
        return seed().queryForList(
                "SELECT id, actor_id, action, result, reason, object_type, object_id"
                        + " FROM audit_event WHERE tenant_id=? AND business_domain='AGENT'"
                        + " AND actor_id=?::uuid AND action=? ORDER BY occurred_at DESC LIMIT 100",
                TENANT_ID, agentRunId.toString(), action);
    }

    @Test
    void invalidHttpRequest_writesExactlyOneRejectedAudit() throws Exception {
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        UUID runId = registerWorkOrderAgentRun("invalid-http", workOrderId);

        // Body is deserializable but missing required @NotNull workOrderId
        String body = "{\"category\":\"水管\",\"riskLevel\":\"NORMAL\","
                + "\"confidence\":0.95,\"targetVersion\":0}";

        MvcResult result = signedPost("/internal/agent-tools/classify-work-order", body, runId, "idem-invalid-" + runId);

        assertEquals(400, result.getResponse().getStatus(),
                "缺少 workOrderId 应返回 400");

        String content = result.getResponse().getContentAsString();
        assertTrue(content.contains("INVALID_TOOL_ARGUMENT"),
                "ProblemDetails 应包含 code=INVALID_TOOL_ARGUMENT: " + content);

        List<Map<String, Object>> events = queryAuditEventsByActor(runId, "TOOL_CALL");
        assertEquals(1, events.size(), "应恰好产生一条 TOOL_CALL 审计");
        Map<String, Object> event = events.get(0);
        assertEquals("REJECTED", event.get("result"), "result 应为 REJECTED");
        String reason = (String) event.get("reason");
        assertNotNull(reason);
        assertTrue(reason.contains("INVALID_TOOL_ARGUMENT"),
                "reason 应包含 INVALID_TOOL_ARGUMENT: " + reason);
        assertEquals("agent_run", event.get("object_type"), "objectType 应回退到 agent_run");
        assertEquals(runId, event.get("object_id"), "objectId 应为 agentRunId");
    }

    @Test
    void missingIdempotencyHeader_writesExactlyOneRejectedAudit() throws Exception {
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        UUID runId = registerWorkOrderAgentRun("no-idem", workOrderId);

        // 记录请求前幂等记录数
        Long beforeIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?", Long.class, TENANT_ID);

        // Body passes Bean Validation, but no Idempotency-Key header
        Integer version = getWorkOrderVersion(workOrderId);
        String body = String.format(
                "{\"workOrderId\":\"%s\",\"category\":\"水管\",\"riskLevel\":\"NORMAL\","
                        + "\"confidence\":0.95,\"targetVersion\":%d}",
                workOrderId, version);

        MvcResult result = signedPost("/internal/agent-tools/classify-work-order", body, runId);

        assertEquals(400, result.getResponse().getStatus(),
                "缺 Idempotency-Key 应返回 400");

        String content = result.getResponse().getContentAsString();
        assertTrue(content.contains("INVALID_TOOL_ARGUMENT"),
                "ProblemDetails 应包含 code=INVALID_TOOL_ARGUMENT: " + content);

        List<Map<String, Object>> events = queryAuditEventsByActor(runId, "TOOL_CALL");
        assertEquals(1, events.size(), "应恰好产生一条 TOOL_CALL 审计");
        Map<String, Object> event = events.get(0);
        assertEquals("REJECTED", event.get("result"));
        String reason = (String) event.get("reason");
        assertNotNull(reason);
        assertTrue(reason.contains("MISSING_IDEMPOTENCY_KEY"),
                "reason 应包含 MISSING_IDEMPOTENCY_KEY: " + reason);

        // 不产生新的 idempotency_record（本测试未发 Idempotency-Key）
        Long afterIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?", Long.class, TENANT_ID);
        assertEquals(beforeIdemCount, afterIdemCount,
                "缺 Idempotency-Key 不应产生新的幂等记录");
    }

    @Test
    void invalidApprovalCombination_writesExactlyOneRejectedAudit() throws Exception {
        UUID workOrderId = seedWorkOrder("PENDING_ASSIGNMENT", "NORMAL");
        UUID runId = registerWorkOrderAgentRun("invalid-approval", workOrderId);
        String idemKey = "idem-invalid-approval-" + runId;

        // 记录请求前状态
        Long beforeApprovalCount = seed().queryForObject(
                "SELECT count(*) FROM approval_request WHERE tenant_id=?", Long.class, TENANT_ID);
        Long beforeIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Long.class, TENANT_ID, idemKey);

        // Valid fields but unsupported actionType/targetType combination
        String body = String.format(
                "{\"actionType\":\"WORK_ORDER_ASSIGNMENT\",\"targetType\":\"unit\","
                        + "\"targetId\":\"%s\",\"reason\":\"测试不支持的组合\","
                        + "\"targetVersion\":\"0\"}",
                workOrderId);

        // 第一次调用
        MvcResult result = signedPost("/internal/agent-tools/request-approval", body, runId, idemKey);

        assertEquals(400, result.getResponse().getStatus(),
                "不支持的 actionType/targetType 组合应返回 400");
        String content = result.getResponse().getContentAsString();
        assertTrue(content.contains("VALIDATION_FAILED"),
                "ProblemDetails 应包含 VALIDATION_FAILED: " + content);

        // 第二次调用（同一 key）：仍应返回 VALIDATION_FAILED，不返回 TASK_IN_PROGRESS
        MvcResult retry = signedPost("/internal/agent-tools/request-approval", body, runId, idemKey);
        assertEquals(400, retry.getResponse().getStatus(),
                "重试同一 key 仍应返回 400");
        assertTrue(retry.getResponse().getContentAsString().contains("VALIDATION_FAILED"),
                "重试不得返回 TASK_IN_PROGRESS: " + retry.getResponse().getContentAsString());

        // 幂等键：precondition 失败在 IdempotentCommand 之前，不产生 idempotency_record
        Long afterIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Long.class, TENANT_ID, idemKey);
        assertEquals(beforeIdemCount, afterIdemCount,
                "precondition 失败不应产生 idempotency_record");

        // 稳定 callId：两次调用只产生一条审计（幂等写入）
        List<Map<String, Object>> events = queryAuditEventsByActor(runId, "TOOL_CALL");
        assertEquals(1, events.size(), "同一 key 的两次调用因稳定 callId 只产生一条审计");
        Map<String, Object> event = events.get(0);
        assertEquals("REJECTED", event.get("result"));
        assertEquals("agent_run", event.get("object_type"),
                "不支持的组合应回退审计目标到 agent_run");
        assertEquals(runId, event.get("object_id"));

        // 不产生新的审批记录
        Long afterApprovalCount = seed().queryForObject(
                "SELECT count(*) FROM approval_request WHERE tenant_id=?", Long.class, TENANT_ID);
        assertEquals(beforeApprovalCount, afterApprovalCount,
                "不支持的组合不应产生审批记录");
    }

    @Test
    void paymentPromiseWithoutRequiredSource_isRejectedByPipeline() throws Exception {
        UUID runId = registerCollectionAgentRun();

        String body = "{\"promisedDate\":\"2099-12-31\"}";

        MvcResult result = signedPost("/internal/agent-tools/record-payment-promise", body, runId,
                "idem-no-target-" + runId);

        assertEquals(400, result.getResponse().getStatus(),
                "缺少来源消息和账单时应由 Pipeline 返回 400");

        String content = result.getResponse().getContentAsString();
        assertTrue(content.contains("INVALID_TOOL_ARGUMENT"),
                "ProblemDetails 应包含 code=INVALID_TOOL_ARGUMENT: " + content);

        List<Map<String, Object>> events = queryAuditEventsByActor(runId, "TOOL_CALL");
        assertEquals(1, events.size(), "应恰好产生一条审计");
        Map<String, Object> event = events.get(0);
        assertEquals("REJECTED", event.get("result"));
        assertEquals("INVALID_TOOL_ARGUMENT", event.get("reason"));
        assertEquals("agent_run", event.get("object_type"),
                "缺少来源对象时应回退到 agent_run");
        assertEquals(runId, event.get("object_id"));
    }

    // ==================== M8-1c 可信业务域测试 ====================

    private UUID registerAgentRun(String agentType, String tag) {
        UUID runId = UUID.randomUUID();
        seed().update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                        + "payload_version,payload,registration_key) VALUES(?,?,?,?,?,'QUEUED','v1','{}'::jsonb,?)",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, runId, agentType,
                "test-m81c-" + tag + ":" + runId);
        return runId;
    }

    private UUID seedCustomerServiceConversation(String controlState) {
        seedCollectionTask("ACTIVE", 0); // 建立合法 owner/unit FK 夹具
        UUID conversationId = UUID.randomUUID();
        UUID ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        seed().update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,processing_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN',?,'PROCESSING',0,NOW(),NOW())",
                conversationId, TENANT_ID, COMMUNITY_ID, ownerId, UNIT_ID, controlState);
        return conversationId;
    }

    private AgentRun registerCustomerServiceRun(UUID conversationId, String tag) {
        return agentRunRegistrationService.registerAgentRun(
                TENANT_ID, COMMUNITY_ID, AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1", Map.of("conversationId", conversationId.toString()),
                "cs-work-item:" + tag + ":" + conversationId, null);
    }

    private String queryAuditBusinessDomain(UUID agentRunId, String action) {
        return seed().queryForObject(
                "SELECT business_domain FROM audit_event WHERE tenant_id=?"
                        + " AND actor_id=?::uuid AND action=? ORDER BY occurred_at DESC LIMIT 1",
                String.class, TENANT_ID, agentRunId.toString(), action);
    }

    private String queryWorkItemAuditDomain(UUID workItemId) {
        return seed().queryForObject(
                "SELECT business_domain FROM audit_event WHERE tenant_id=?"
                        + " AND action='WORK_ITEM_CREATED' AND object_type='work_item'"
                        + " AND object_id=?::uuid",
                String.class, TENANT_ID, workItemId.toString());
    }

    /** 从 create-work-item 响应中提取 workItemId UUID。 */
    private UUID extractWorkItemId(String responseBody) {
        // 响应格式: {"outcome":"WORK_ITEM_CREATED","workItemId":"<uuid>"}
        String marker = "\"workItemId\":\"";
        int start = responseBody.indexOf(marker);
        if (start < 0) throw new AssertionError("响应中未找到 workItemId: " + responseBody);
        start += marker.length();
        int end = responseBody.indexOf("\"", start);
        return UUID.fromString(responseBody.substring(start, end));
    }

    @Test
    void customerServiceCreateWorkItem_usesCustomerServiceDomain() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        UUID runId = registerCustomerServiceRun(conversationId, "cs-wi").getAgentRunId();

        String body = "{\"type\":\"CONVERSATION\",\"summary\":\"业主咨询物业费\","
                + "\"objectId\":\"" + conversationId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body, runId,
                "idem-cs-wi-" + runId);

        assertEquals(200, result.getResponse().getStatus(),
                "CUSTOMER_SERVICE create-work-item 应成功: " + result.getResponse().getContentAsString());
        UUID workItemId = extractWorkItemId(result.getResponse().getContentAsString());

        // TOOL_CALL 审计统一使用 AGENT domain
        String toolDomain = queryAuditBusinessDomain(runId, "TOOL_CALL");
        assertEquals("AGENT", toolDomain, "TOOL_CALL 审计统一使用 AGENT domain");

        // WorkItem 审计：精确按 workItemId 查询
        String workItemDomain = queryWorkItemAuditDomain(workItemId);
        assertEquals("CUSTOMER_SERVICE", workItemDomain,
                "WorkItem audit domain 必须来自可信 agentType");
    }

    @Test
    void customerServiceL3WorkItem_auditsConversationTarget() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        UUID runId = registerCustomerServiceRun(conversationId, "cs-l3-target").getAgentRunId();
        String body = "{\"type\":\"L3_CASE\",\"summary\":\"客服降级\","
                + "\"objectId\":\"" + conversationId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body, runId,
                "idem-cs-l3-target-" + runId);

        assertEquals(200, result.getResponse().getStatus());
        List<Map<String, Object>> events = queryAuditEventsByActor(runId, "TOOL_CALL");
        assertEquals(1, events.size());
        assertEquals("conversation", events.get(0).get("object_type"));
        assertEquals(conversationId, events.get(0).get("object_id"));
    }

    @Test
    void customerServiceL3WorkItem_marksBoundConversationWaitingStaff() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        AgentRun run = registerCustomerServiceRun(conversationId, "cs-escalation");
        String body = "{\"type\":\"L3_CASE\",\"summary\":\"置信度不足，转人工\","
                + "\"objectId\":\"" + conversationId + "\"}";

        String idempotencyKey = "idem-cs-escalation-" + conversationId;
        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body,
                run.getAgentRunId(), idempotencyKey);
        MvcResult replay = signedPost("/internal/agent-tools/create-work-item", body,
                run.getAgentRunId(), idempotencyKey);

        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        assertEquals(200, replay.getResponse().getStatus(), replay.getResponse().getContentAsString());
        assertEquals(extractWorkItemId(result.getResponse().getContentAsString()),
                extractWorkItemId(replay.getResponse().getContentAsString()));
        assertEquals("WAITING_STAFF", seed().queryForObject(
                "SELECT status FROM conversation WHERE tenant_id=? AND id=?",
                String.class, TENANT_ID, conversationId));
        assertEquals(1L, seed().queryForObject(
                "SELECT version FROM conversation WHERE tenant_id=? AND id=?",
                Long.class, TENANT_ID, conversationId));
        assertEquals(1, seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=?",
                Integer.class, TENANT_ID, conversationId));
    }

    @Test
    void customerServiceL3WorkItem_rejectsMismatchedConversationWithoutSideEffects() throws Exception {
        UUID requestedConversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        UUID sourceConversationId = UUID.randomUUID();
        AgentRun run = registerCustomerServiceRun(sourceConversationId, "cs-mismatch");
        String idempotencyKey = "idem-cs-mismatch-" + requestedConversationId;
        String body = "{\"type\":\"L3_CASE\",\"summary\":\"置信度不足，转人工\","
                + "\"objectId\":\"" + requestedConversationId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body,
                run.getAgentRunId(), idempotencyKey);

        assertEquals(409, result.getResponse().getStatus());
        assertEquals("OPEN", seed().queryForObject(
                "SELECT status FROM conversation WHERE tenant_id=? AND id=?",
                String.class, TENANT_ID, requestedConversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=?",
                Integer.class, TENANT_ID, requestedConversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID, "agent-tool:create-work-item:" + idempotencyKey));
    }

    @Test
    void customerServiceL3WorkItem_rejectsHumanTakeoverWithoutSideEffects() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("HUMAN_TAKEOVER");
        AgentRun run = registerCustomerServiceRun(conversationId, "cs-takeover");
        String idempotencyKey = "idem-cs-takeover-" + conversationId;
        String body = "{\"type\":\"L3_CASE\",\"summary\":\"置信度不足，转人工\","
                + "\"objectId\":\"" + conversationId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body,
                run.getAgentRunId(), idempotencyKey);

        assertEquals(409, result.getResponse().getStatus());
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=?",
                Integer.class, TENANT_ID, conversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID, "agent-tool:create-work-item:" + idempotencyKey));
    }

    @Test
    void customerServiceL3WorkItem_rejectsMissingObjectIdWithoutSideEffects() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        AgentRun run = registerCustomerServiceRun(conversationId, "cs-missing-object");
        String idempotencyKey = "idem-cs-missing-object-" + conversationId;
        String body = "{\"type\":\"L3_CASE\",\"summary\":\"置信度不足，转人工\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body,
                run.getAgentRunId(), idempotencyKey);

        assertEquals(400, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains("INVALID_TOOL_ARGUMENT"));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=?",
                Integer.class, TENANT_ID, conversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID, "agent-tool:create-work-item:" + idempotencyKey));
    }

    @Test
    void customerServiceCannotCreateCrossDomainWorkItemType() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        AgentRun run = registerCustomerServiceRun(conversationId, "cs-cross-domain-type");
        String idempotencyKey = "idem-cs-cross-domain-type-" + conversationId;
        String body = "{\"type\":\"WORK_ORDER_INSPECTION\",\"summary\":\"越权类型\","
                + "\"objectId\":\"" + conversationId + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body,
                run.getAgentRunId(), idempotencyKey);

        assertEquals(400, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains("INVALID_TOOL_ARGUMENT"));
        assertEquals("OPEN", seed().queryForObject(
                "SELECT status FROM conversation WHERE tenant_id=? AND id=?",
                String.class, TENANT_ID, conversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=?",
                Integer.class, TENANT_ID, conversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID, "agent-tool:create-work-item:" + idempotencyKey));
    }

    @Test
    void customerServiceL3WorkItem_rollsBackWhenTakeoverCommitsAfterGate() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        AgentRun run = registerCustomerServiceRun(conversationId, "cs-concurrent-takeover");
        String idempotencyKey = "idem-cs-concurrent-takeover-" + conversationId;
        String body = "{\"type\":\"L3_CASE\",\"summary\":\"置信度不足，转人工\","
                + "\"objectId\":\"" + conversationId + "\"}";
        CountDownLatch beforeStatusUpdate = new CountDownLatch(1);
        CountDownLatch allowStatusUpdate = new CountDownLatch(1);
        doAnswer(invocation -> {
            beforeStatusUpdate.countDown();
            assertTrue(allowStatusUpdate.await(10, TimeUnit.SECONDS));
            return invocation.callRealMethod();
        }).when(conversationStateUpdater).markWaitingStaff(eq(TENANT_ID), eq(conversationId));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var request = executor.submit(() -> signedPost(
                    "/internal/agent-tools/create-work-item", body,
                    run.getAgentRunId(), idempotencyKey));
            assertTrue(beforeStatusUpdate.await(10, TimeUnit.SECONDS));
            seed().update("UPDATE conversation SET control_state='HUMAN_TAKEOVER',"
                            + " version=version+1, updated_at=NOW() WHERE tenant_id=? AND id=?",
                    TENANT_ID, conversationId);
            allowStatusUpdate.countDown();

            MvcResult result = request.get(10, TimeUnit.SECONDS);
            assertEquals(409, result.getResponse().getStatus());
        } finally {
            allowStatusUpdate.countDown();
            executor.shutdownNow();
        }
        assertEquals("HUMAN_TAKEOVER", seed().queryForObject(
                "SELECT control_state FROM conversation WHERE tenant_id=? AND id=?",
                String.class, TENANT_ID, conversationId));
        assertEquals("OPEN", seed().queryForObject(
                "SELECT status FROM conversation WHERE tenant_id=? AND id=?",
                String.class, TENANT_ID, conversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=?",
                Integer.class, TENANT_ID, conversationId));
        assertEquals(0, seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT_ID, "agent-tool:create-work-item:" + idempotencyKey));
    }

    @Test
    void workOrderCreateL3WorkItem_usesWorkOrderDomain() throws Exception {
        UUID runId = registerAgentRun("WORK_ORDER", "wo-l3");

        String body = "{\"type\":\"L3_CASE\",\"summary\":\"高风险工单转人工\","
                + "\"objectId\":\"" + UUID.randomUUID() + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body, runId,
                "idem-wo-l3-" + runId);

        assertEquals(200, result.getResponse().getStatus(),
                "WORK_ORDER L3_CASE 应成功: " + result.getResponse().getContentAsString());
        UUID workItemId = extractWorkItemId(result.getResponse().getContentAsString());

        String workItemDomain = queryWorkItemAuditDomain(workItemId);
        assertEquals("WORK_ORDER", workItemDomain,
                "L3_CASE 的 WorkItem audit domain 必须为 WORK_ORDER（来自可信 agentType）");
    }

    @Test
    void collectionCreateWorkItem_usesCollectionDomain() throws Exception {
        UUID runId = registerAgentRun("COLLECTION", "col-wi");

        String body = "{\"type\":\"COLLECTION\",\"summary\":\"催缴任务\","
                + "\"objectId\":\"" + UUID.randomUUID() + "\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body, runId,
                "idem-col-wi-" + runId);

        assertEquals(200, result.getResponse().getStatus(),
                "COLLECTION create-work-item 应成功: " + result.getResponse().getContentAsString());
        UUID workItemId = extractWorkItemId(result.getResponse().getContentAsString());

        String workItemDomain = queryWorkItemAuditDomain(workItemId);
        assertEquals("COLLECTION", workItemDomain,
                "WorkItem audit domain 必须来自可信 agentType");
    }

    @Test
    void clientPayload_cannotOverrideBusinessDomain() throws Exception {
        UUID conversationId = seedCustomerServiceConversation("AGENT_ACTIVE");
        UUID runId = registerCustomerServiceRun(conversationId, "override").getAgentRunId();

        // 客户端尝试注入 businessDomain=SECURITY（DTO 不接受此字段，应被 Jackson 忽略）
        String body = "{\"type\":\"CONVERSATION\",\"summary\":\"测试客户端覆盖\","
                + "\"objectId\":\"" + conversationId
                + "\",\"businessDomain\":\"SECURITY\"}";

        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body, runId,
                "idem-override-" + runId);

        assertEquals(200, result.getResponse().getStatus(),
                "客户端注入 businessDomain 不应导致失败（DTO 忽略未知字段）");
        UUID workItemId = extractWorkItemId(result.getResponse().getContentAsString());

        String workItemDomain = queryWorkItemAuditDomain(workItemId);
        assertEquals("CUSTOMER_SERVICE", workItemDomain,
                "客户端注入的 businessDomain=SECURITY 必须被忽略，domain 来自可信 agentType");
    }

    @Test
    void unknownAgentType_cannotCreateWorkItem() throws Exception {
        // 注册一个不在 create-work-item 白名单中的 agentType
        UUID runId = registerAgentRun("UNKNOWN_TYPE", "unknown");
        String idemKey = "idem-unknown-" + runId;

        // 记录请求前状态
        Long beforeIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Long.class, TENANT_ID, idemKey);

        String body = "{\"type\":\"CONVERSATION\",\"summary\":\"未知 Agent 类型\","
                + "\"objectId\":\"" + UUID.randomUUID() + "\"}";

        // 第一次调用：ToolPipeline AGENT_TYPE_NOT_ALLOWED 拒绝
        MvcResult result = signedPost("/internal/agent-tools/create-work-item", body, runId, idemKey);

        assertEquals(403, result.getResponse().getStatus(),
                "未知 Agent 类型应由白名单拒绝，返回 403");
        String content = result.getResponse().getContentAsString();
        assertTrue(content.contains("FORBIDDEN"),
                "ProblemDetails 应包含 FORBIDDEN: " + content);

        // 第二次调用（同一 key）：仍返回 403，不返回 TASK_IN_PROGRESS
        MvcResult retry = signedPost("/internal/agent-tools/create-work-item", body, runId, idemKey);
        assertEquals(403, retry.getResponse().getStatus(),
                "重试同一 key 仍应返回 403");
        assertTrue(retry.getResponse().getContentAsString().contains("FORBIDDEN"),
                "重试不得返回 TASK_IN_PROGRESS: " + retry.getResponse().getContentAsString());

        // 不创建 WorkItem
        Long workItemCount = seed().queryForObject(
                "SELECT count(*) FROM work_item WHERE summary='未知 Agent 类型'"
                        + " AND tenant_id=?", Long.class, TENANT_ID);
        assertEquals(0L, workItemCount, "未知 Agent 类型不应创建 WorkItem");

        // 不产生 idempotency_record（白名单失败在 IdempotentCommand 之前）
        Long afterIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Long.class, TENANT_ID, idemKey);
        assertEquals(beforeIdemCount, afterIdemCount,
                "白名单失败不应产生 idempotency_record");

        // 稳定 callId：两次调用只产生一条审计
        List<Map<String, Object>> events = queryAuditEventsByActor(runId, "TOOL_CALL");
        assertEquals(1, events.size(), "同一 key 的两次调用因稳定 callId 只产生一条审计");
        assertEquals("REJECTED", events.get(0).get("result"));
        assertEquals("AGENT_TYPE_NOT_ALLOWED", events.get(0).get("reason"));
    }
}
