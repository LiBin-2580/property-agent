package com.propertyagent.server.operations;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M8-4d Dashboard + M8-4c 统一任务详情集成测试。
 *
 * <p>覆盖：Dashboard 六项指标、unavailableMetrics、角色权限、
 * Task 来源类型、状态规范化、跨 Tenant、ROLE-005。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class DashboardAndTaskIntegrationTest {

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
        registry.add("app.seed.tenant-id", () -> TENANT_A.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_A.toString());
    }

    @MockitoBean
    private MinioClient minioClient;
    @MockitoBean
    private CurrentActorService currentActorService;
    @MockitoBean
    private TaskRuntimeStatusPort runtimeStatusPort;
    @Autowired
    private MockMvc mockMvc;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID OPERATOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID OTHER_USER = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final UUID BUILDING_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID UNIT_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        // 按 FK 依赖顺序清理所有测试相关表
        seed.execute("TRUNCATE TABLE work_order_event CASCADE");
        seed.execute("TRUNCATE TABLE work_order_attachment CASCADE");
        seed.execute("TRUNCATE TABLE work_order_assignment CASCADE");
        seed.execute("TRUNCATE TABLE work_order_timeout_settings CASCADE");
        seed.execute("TRUNCATE TABLE work_order CASCADE");
        seed.execute("TRUNCATE TABLE bill CASCADE");
        seed.execute("TRUNCATE TABLE property_owner_binding CASCADE");
        seed.execute("TRUNCATE TABLE owner_account CASCADE");
        seed.execute("TRUNCATE TABLE owner_contact CASCADE");
        seed.execute("TRUNCATE TABLE property_unit CASCADE");
        seed.execute("TRUNCATE TABLE building CASCADE");
        seed.execute("TRUNCATE TABLE internal_account CASCADE");
        seed.execute("TRUNCATE TABLE work_item CASCADE");
        seed.execute("TRUNCATE TABLE agent_run CASCADE");
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        seed.execute("TRUNCATE TABLE agent_control CASCADE");
        seed.execute("TRUNCATE TABLE approval_request CASCADE");
        seed.execute("DELETE FROM idempotency_record WHERE key LIKE 'failed-task:%'");
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,?,'ACTIVE') ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B", "ACTIVE");
        // 预置共用 building + unit（所有测试共享，TRUNCATE 后重建）
        seed.update("INSERT INTO building(id,tenant_id,community_id,name) VALUES(?,?,?,?)",
                BUILDING_ID, TENANT_A, COMMUNITY_A, "测试楼栋");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area) VALUES(?,?,?,?,?,?)",
                UNIT_ID, TENANT_A, COMMUNITY_A, BUILDING_ID, "TEST-001", 80.0);
        setContextAndMock("ROLE-001");
    }

    // ==================== Dashboard ====================

    @Test
    void dashboard_empty_returnsNullMetricsAndUnavailable() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingWorkItems").isNumber())
                .andExpect(jsonPath("$.unavailableMetrics").isArray());
    }

    @Test
    void dashboard_withWorkItems_returnsPendingCount() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING");
        insertWorkItem("BILLING", "PENDING");
        insertWorkItem("CUSTOMER_SERVICE", "DONE");

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingWorkItems").value(2));
    }

    @Test
    void dashboard_allSixMetricsRegistered_noUnregistered() throws Exception {
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingWorkItems").isNumber())
                .andExpect(jsonPath("$.overdueWorkOrders").isNumber())
                .andExpect(jsonPath("$.pendingApprovals").isNumber())
                .andExpect(jsonPath("$.activeDisputes").isNumber())
                .andExpect(jsonPath("$.pausedAgents").isArray())
                .andExpect(jsonPath("$.arrearsSummary").isMap())
                .andExpect(jsonPath("$.arrearsSummary.count").isNumber())
                .andExpect(jsonPath("$.arrearsSummary.amount").isString())
                .andExpect(jsonPath("$.unavailableMetrics").isArray())
                .andExpect(jsonPath("$.unavailableMetrics.length()").value(0));
    }

    @Test
    void dashboard_pendingApprovalsMatchesRole001QueueAndExcludesHiddenFinance() throws Exception {
        insertApproval(false, OTHER_USER);
        insertApproval(false, OPERATOR_ID);
        insertApproval(true, OTHER_USER);

        mockMvc.perform(get("/api/v1/approval-requests?scope=pending")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingApprovals").value(2));
    }

    @Test
    void dashboard_pendingApprovalsMatchesRole002OwnRequestsOnly() throws Exception {
        insertApproval(false, OPERATOR_ID);
        insertApproval(false, OTHER_USER);
        insertApproval(true, OTHER_USER);

        mockMvc.perform(get("/api/v1/approval-requests?scope=pending")
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingApprovals").value(1));
    }

    @Test
    void dashboard_pendingApprovalsMatchesCombinedRoleQueueUnion() throws Exception {
        insertApproval(false, OPERATOR_ID);
        insertApproval(true, OTHER_USER);
        insertApproval(false, OTHER_USER);

        mockMvc.perform(get("/api/v1/approval-requests?scope=pending")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mockMvc.perform(get("/api/v1/dashboard/summary")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingApprovals").value(2));
    }

    @Test
    void dashboard_pendingApprovalsIsZeroWithoutApprovalReadRole() throws Exception {
        insertApproval(false, OTHER_USER);
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingApprovals").value(0));
    }

    @Test
    void dashboard_role004_onlySeesAssignedWorkOrders() throws Exception {
        insertWorkItem("WORK_ORDER", "PENDING"); // 分配给 OPERATOR_ID
        insertWorkItemFor("WORK_ORDER", "PENDING", UUID.randomUUID()); // 分配给他人

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingWorkItems").value(1));
    }

    @Test
    void dashboard_role002_doesNotSeeAgentScope() throws Exception {
        // 插入 AGENT scope 的暂停控制项
        seed.update("INSERT INTO agent_control(id,tenant_id,community_id,scope_type,scope_id,state,reason,operated_by,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, "AGENT",
                UUID.randomUUID(), "PAUSED", "测试暂停", OPERATOR_ID, 0L);

        // ROLE-002 不应看到 AGENT scope
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pausedAgents").isArray())
                .andExpect(jsonPath("$.pausedAgents.length()").value(0));
    }

    // ==================== Dashboard 行为验证 ====================

    @Test
    void dashboard_overdueWorkOrder_pendingAcceptance_timeout() throws Exception {
        UUID workOrderId = insertWorkOrder(OPERATOR_ID);
        // 更新工单状态为 PENDING_ACCEPTANCE
        seed.update("UPDATE work_order SET status='PENDING_ACCEPTANCE' WHERE id=?", workOrderId);
        // 插入 ASSIGNED 派单，assigned_at 在31分钟前（超过默认30分钟接单时限）
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,status,assigned_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,NOW() - interval '31 minutes')",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, workOrderId, OPERATOR_ID, "STAFF", "测试", "ASSIGNED");

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(1));
    }

    @Test
    void dashboard_overdueWorkOrder_inProgress_timeout() throws Exception {
        UUID workOrderId = insertWorkOrder(OPERATOR_ID);
        // 设置 expected_completion_at 在过去
        seed.update("UPDATE work_order SET status='IN_PROGRESS', expected_completion_at=NOW() - interval '1 hour' WHERE id=?",
                workOrderId);

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(1));
    }

    @Test
    void dashboard_overdueWorkOrder_pendingInspection_timeout() throws Exception {
        UUID workOrderId = insertWorkOrder(OPERATOR_ID);
        // 设置 completed_at 在24小时前（超过默认验收时限）
        seed.update("UPDATE work_order SET status='PENDING_INSPECTION', completed_at=NOW() - interval '25 hours' WHERE id=?",
                workOrderId);

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(1));
    }

    @Test
    void dashboard_overdueWorkOrder_role004_onlySelf() throws Exception {
        UUID myWorkOrder = insertWorkOrder(OPERATOR_ID);
        UUID otherWorkOrder = insertWorkOrder(OTHER_USER);
        seed.update("UPDATE work_order SET expected_completion_at=NOW() - interval '1 hour' WHERE id IN (?,?)",
                myWorkOrder, otherWorkOrder);

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(2));

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(1));
    }

    @Test
    void dashboard_arrears_excludeNotYetDue() throws Exception {
        // 已到期欠费
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, UNIT_ID, "PROPERTY_FEE", 1000, 0, 1000,
                java.sql.Date.valueOf("2026-01-01"), java.sql.Date.valueOf("2026-01-31"),
                java.sql.Date.valueOf("2026-02-10"), "CONFIRMED_UNPAID");
        // 未到期账单
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, UNIT_ID, "PROPERTY_FEE", 2000, 0, 2000,
                java.sql.Date.valueOf("2026-03-01"), java.sql.Date.valueOf("2026-03-31"),
                java.sql.Date.valueOf("2099-12-31"), "CONFIRMED_UNPAID");

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arrearsSummary.count").value(1))
                .andExpect(jsonPath("$.arrearsSummary.amount").value("1000.00"));
    }

    @Test
    void dashboard_role003_cannotSeeOverdueWorkOrders() throws Exception {
        insertWorkOrder(OPERATOR_ID);
        seed.update("UPDATE work_order SET expected_completion_at=NOW() - interval '1 hour' WHERE tenant_id=?", TENANT_A);

        // ROLE-003（BILLING/COLLECTION）不可见超时工单
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(0));
    }

    @Test
    void dashboard_role002_cannotSeeArrears() throws Exception {
        // ROLE-002（CUSTOMER_SERVICE）不可见欠费
        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arrearsSummary.count").value(0))
                .andExpect(jsonPath("$.arrearsSummary.amount").value("0"));
    }

    @Test
    void dashboard_overdueWorkOrder_timeoutOverride() throws Exception {
        UUID workOrderId = insertWorkOrder(OPERATOR_ID);
        // 更新工单状态为 PENDING_ACCEPTANCE
        seed.update("UPDATE work_order SET status='PENDING_ACCEPTANCE' WHERE id=?", workOrderId);
        // 设置单工单接单时限为5分钟
        seed.update("INSERT INTO work_order_timeout_settings(id,tenant_id,community_id,work_order_id,acceptance_timeout_minutes,inspection_timeout_hours,updated_by,version)"
                        + " VALUES(?,?,?,?,?,?,?,1)",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, workOrderId, 5, 24, OPERATOR_ID);
        // 派单10分钟前（超过5分钟 override，但未超过默认30分钟）
        seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,reason,status,assigned_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,NOW() - interval '10 minutes')",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, workOrderId, OPERATOR_ID, "STAFF", "测试", "ASSIGNED");

        mockMvc.perform(get("/api/v1/dashboard/summary").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdueWorkOrders").value(1));
    }

    // ==================== 统一任务详情 ====================

    @Test
    void task_agentRun_returnsNormalizedStatus() throws Exception {
        UUID agentRunId = UUID.randomUUID();
        insertAgentRun(agentRunId, "CUSTOMER_SERVICE", "QUEUED");

        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceType").value("AGENT_RUN"))
                .andExpect(jsonPath("$.status").value("PENDING")) // QUEUED → PENDING
                .andExpect(jsonPath("$.businessDomain").doesNotExist()); // businessDomain 不在响应中
    }

    @Test
    void taskRuntimeStatusUsesTrustedAuthorizedScopeAndReturnsOnlyRuntimeMetadata() throws Exception {
        UUID runId = UUID.randomUUID();
        insertAgentRun(runId, "CUSTOMER_SERVICE", "SUCCEEDED");
        var query = new TaskRuntimeStatusPort.ReadRequest(runId, TENANT_A, COMMUNITY_A, "CUSTOMER_SERVICE");
        var snapshot = new TaskRuntimeStatusPort.Snapshot(
                TaskRuntimeStatusPort.RunStatus.WAITING_HUMAN,
                Instant.parse("2026-11-15T16:00:00Z"),
                Instant.parse("2026-11-15T16:01:00Z"),
                Instant.parse("2026-11-15T16:02:00Z"));
        when(runtimeStatusPort.read(query)).thenReturn(
                new TaskRuntimeStatusPort.RuntimeStatus(TaskRuntimeStatusPort.Availability.AVAILABLE, snapshot));

        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status")
                        .header("X-Tenant-Id", TENANT_B.toString())
                        .header("X-Community-Id", COMMUNITY_B.toString())
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.snapshot.status").value("WAITING_HUMAN"))
                .andExpect(jsonPath("$.snapshot.createdAt").value("2026-11-15T16:00:00Z"))
                .andExpect(jsonPath("$.snapshot.updatedAt").value("2026-11-15T16:01:00Z"))
                .andExpect(jsonPath("$.snapshot.observedAt").value("2026-11-15T16:02:00Z"))
                .andExpect(jsonPath("$.snapshot.agentType").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.snapshot.lastError").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.runId").doesNotHaveJsonPath());
    }

    @Test
    void taskRuntimeStatusBlocksCrossDomainAndRoleWithoutReadingRuntime() throws Exception {
        UUID workOrderId = insertWorkOrder(OPERATOR_ID);
        UUID runId = UUID.randomUUID();
        insertAgentRunWithWorkOrder(runId, "WORK_ORDER", "SUCCEEDED", workOrderId);

        // 维修人员满足旧任务详情的对象权限，Runtime 路由仍须先通过管理端角色门禁。
        mockMvc.perform(get("/api/v1/tasks/" + runId).with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status").with(authenticatedUser("ROLE-005")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isNotFound());
        verifyNoInteractions(runtimeStatusPort);
    }

    @Test
    void taskRuntimeStatusDoesNotRevealCrossScopeOrNonAgentTasks() throws Exception {
        UUID runId = UUID.randomUUID();
        insertAgentRun(runId, "COLLECTION", "SUCCEEDED");
        UUID workflowId = UUID.randomUUID();
        insertWorkflowTask(workflowId, "import_validate", "SUCCEEDED");

        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status")
                        .with(authenticatedUserInTenant(TENANT_B, COMMUNITY_A, "ROLE-001")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status")
                        .with(authenticatedUserInTenant(TENANT_A, COMMUNITY_B, "ROLE-001")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/tasks/" + workflowId + "/runtime-status").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/tasks/" + UUID.randomUUID() + "/runtime-status").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isNotFound());
        verifyNoInteractions(runtimeStatusPort);
    }

    @Test
    void taskRuntimeStatusDistinguishesMissingAndUnavailableWithoutJavaState() throws Exception {
        UUID runId = UUID.randomUUID();
        insertAgentRun(runId, "COLLECTION", "SUCCEEDED");
        var query = new TaskRuntimeStatusPort.ReadRequest(runId, TENANT_A, COMMUNITY_A, "COLLECTION");
        when(runtimeStatusPort.read(query)).thenReturn(
                new TaskRuntimeStatusPort.RuntimeStatus(TaskRuntimeStatusPort.Availability.NOT_RECORDED, null),
                new TaskRuntimeStatusPort.RuntimeStatus(TaskRuntimeStatusPort.Availability.UNAVAILABLE, null));

        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("NOT_RECORDED"))
                .andExpect(jsonPath("$.snapshot").value(org.hamcrest.Matchers.nullValue()));
        mockMvc.perform(get("/api/v1/tasks/" + runId + "/runtime-status").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.snapshot").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void task_workflowTask_returnsNormalizedStatus() throws Exception {
        UUID taskId = UUID.randomUUID();
        insertWorkflowTask(taskId, "import_validate", "SUCCEEDED");

        mockMvc.perform(get("/api/v1/tasks/" + taskId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceType").value("WORKFLOW_TASK"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void task_crossTenant_returns404() throws Exception {
        UUID agentRunId = UUID.randomUUID();
        insertAgentRun(agentRunId, "CUSTOMER_SERVICE", "QUEUED");

        mockMvc.perform(get("/api/v1/tasks/" + agentRunId)
                        .with(authenticatedUserInTenant(TENANT_B, COMMUNITY_B, "ROLE-001")))
                .andExpect(status().isNotFound());
    }

    @Test
    void task_role002_agentDomain_returns404() throws Exception {
        UUID agentRunId = UUID.randomUUID();
        insertAgentRun(agentRunId, "WORK_ORDER", "QUEUED");

        // ROLE-002 只能看 CUSTOMER_SERVICE 域
        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-002")))
                .andExpect(status().isNotFound());
    }

    @Test
    void task_role004_assignedRepairer_canAccess() throws Exception {
        // 创建工单，分配给 OPERATOR_ID
        UUID workOrderId = insertWorkOrder(OPERATOR_ID);
        UUID agentRunId = UUID.randomUUID();
        insertAgentRunWithWorkOrder(agentRunId, "WORK_ORDER", "SUCCEEDED", workOrderId);

        // ROLE-004 且 OPERATOR_ID 是 assigned_repairer → 200
        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void task_role004_otherRepairer_returns404() throws Exception {
        UUID workOrderId = insertWorkOrder(OTHER_USER);
        UUID agentRunId = UUID.randomUUID();
        insertAgentRunWithWorkOrder(agentRunId, "WORK_ORDER", "SUCCEEDED", workOrderId);

        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-004")))
                .andExpect(status().isNotFound());
    }

    @Test
    void task_role005_boundOwner_canAccess() throws Exception {
        UUID workOrderId = insertWorkOrder(OTHER_USER);
        insertOwnerBinding(OPERATOR_ID, UNIT_ID, false);

        UUID agentRunId = UUID.randomUUID();
        insertAgentRunWithWorkOrder(agentRunId, "WORK_ORDER", "SUCCEEDED", workOrderId);

        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-005")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void task_role005_unboundOwner_returns404() throws Exception {
        UUID workOrderId = insertWorkOrder(OTHER_USER);

        UUID agentRunId = UUID.randomUUID();
        insertAgentRunWithWorkOrder(agentRunId, "WORK_ORDER", "SUCCEEDED", workOrderId);

        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-005")))
                .andExpect(status().isNotFound());
    }

    @Test
    void task_role004and005_unionAuthorization() throws Exception {
        UUID workOrderId = insertWorkOrder(OTHER_USER);
        insertOwnerBinding(OPERATOR_ID, UNIT_ID, true);

        UUID agentRunId = UUID.randomUUID();
        insertAgentRunWithWorkOrder(agentRunId, "WORK_ORDER", "SUCCEEDED", workOrderId);

        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-004", "ROLE-005")))
                .andExpect(status().isOk());
    }

    @Test
    void task_nonExistent_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/tasks/" + UUID.randomUUID()).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isNotFound());
    }

    @Test
    void task_role005_cannotAccessCustomerService() throws Exception {
        UUID agentRunId = UUID.randomUUID();
        insertAgentRun(agentRunId, "CUSTOMER_SERVICE", "SUCCEEDED");

        // ROLE-005 只能看 WORK_ORDER 域，不能看 CUSTOMER_SERVICE
        mockMvc.perform(get("/api/v1/tasks/" + agentRunId).with(authenticatedUser("ROLE-005")))
                .andExpect(status().isNotFound());
    }

    @Test
    void task_importBatch_crossCommunity_returns404() throws Exception {
        // 插入 Tenant A + Community B 的 import_batch
        UUID batchId = UUID.randomUUID();
        seed.update("INSERT INTO import_batch(id,tenant_id,community_id,file_name,template_version,status,object_key,version,created_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,NOW())",
                batchId, TENANT_A, COMMUNITY_B, "test.xlsx", "v1", "CONFIRMED", "test-key-" + batchId, 0L);

        // Tenant A + Community A 查询 → 404（跨 Community）
        mockMvc.perform(get("/api/v1/tasks/" + batchId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isNotFound());
    }

    // ==================== Helpers ====================

    private void insertWorkItem(String domain, String status) {
        insertWorkItemFor(domain, status, OPERATOR_ID);
    }

    private void insertApproval(boolean financeOnly, UUID requesterId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO approval_request(id,tenant_id,community_id,action_type,target_type,target_id,"
                        + "target_summary,target_version,status,risk_level,requires_role003,requester_id,requester_name,"
                        + "reason,expected_side_effects,payload,expires_at) "
                        + "VALUES(?,?,?,?,?,?,?,0,'PENDING','L2',?,?,?,?,?,?::jsonb,NOW()+INTERVAL '1 day')",
                id, TENANT_A, COMMUNITY_A,
                financeOnly ? "COLLECTION_RESUME" : "WORK_ORDER_ASSIGNMENT",
                financeOnly ? "serviceDispute" : "workOrder", UUID.randomUUID(), "测试审批",
                financeOnly, requesterId, "测试发起人", "回归测试", "无", "{}");
    }

    private void insertWorkItemFor(String domain, String status, UUID assignedTo) {
        seed.update("INSERT INTO work_item(id,tenant_id,community_id,type,status,object_id,summary,assigned_to_id,business_domain,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, mapType(domain), status,
                UUID.randomUUID(), "测试", assignedTo, domain, 0L);
    }

    private void insertAgentRun(UUID agentRunId, String agentType, String status) {
        seed.update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,payload_version,payload,registration_key,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?::jsonb,?,0,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, agentRunId, agentType, status,
                "agent-run-v1", "{}", "test-task-" + agentRunId);
    }

    /** 插入 AgentRun，payload 包含 workOrderId。 */
    private void insertAgentRunWithWorkOrder(UUID agentRunId, String agentType, String status, UUID workOrderId) {
        String payload = "{\"workOrderId\":\"" + workOrderId + "\"}";
        seed.update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,payload_version,payload,registration_key,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?::jsonb,?,0,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, agentRunId, agentType, status,
                "agent-run-v1", payload, "test-task-wo-" + agentRunId);
    }

    /** 插入工单（含维修人员 internal_account FK + assigned_repairer_id）。building/unit 在 setUp 中预置。 */
    private UUID insertWorkOrder(UUID assignedRepairerId) {
        UUID workOrderId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status) VALUES(?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                assignedRepairerId, TENANT_A, COMMUNITY_A,
                "repairer-" + assignedRepairerId.toString().substring(0, 8),
                "维修人员", "test-hash", "ACTIVE");
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone,status,assigned_repairer_id,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                workOrderId, TENANT_A, COMMUNITY_A, UNIT_ID, "WO-" + workOrderId.toString().substring(0, 8),
                "测试工单", "13800000000", "IN_PROGRESS", assignedRepairerId);
        return workOrderId;
    }

    /** 插入业主绑定（含 FK 链：owner_contact → owner_account → binding）。 */
    private void insertOwnerBinding(UUID ownerAccountId, UUID unitId, boolean isPrimaryPayer) {
        UUID contactId = UUID.randomUUID();
        // owner_contact（FK 前置）
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone) VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING",
                contactId, TENANT_A, COMMUNITY_A, "测试业主", "1390000" + ownerAccountId.toString().substring(0, 4));
        // owner_account（FK 前置）
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status) VALUES(?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                ownerAccountId, TENANT_A, COMMUNITY_A, contactId, "1390000" + ownerAccountId.toString().substring(0, 4), "test-hash", "ACTIVE");
        // binding
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,CURRENT_DATE,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, unitId, ownerAccountId, isPrimaryPayer);
    }

    private void insertWorkflowTask(UUID taskId, String type, String status) {
        seed.update("INSERT INTO workflow_task(id,tenant_id,community_id,type,status,payload,payload_version,business_key,attempts,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?::jsonb,?,?,?,NOW(),NOW())",
                taskId, TENANT_A, COMMUNITY_A, type, status, "{}", "v1", "test-wf-" + taskId, 0);
    }

    private static String mapType(String domain) {
        return switch (domain) {
            case "CUSTOMER_SERVICE" -> "CONVERSATION";
            case "WORK_ORDER" -> "WORK_ORDER_INSPECTION";
            case "COLLECTION" -> "COLLECTION";
            case "BILLING" -> "FAILED_TASK";
            default -> "L3_CASE";
        };
    }

    private void setContextAndMock(String... roles) {
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(OPERATOR_ID, "测试管理员", List.of(roles))));
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_ID));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(String... roles) {
        return authenticatedUserInTenant(TENANT_A, COMMUNITY_A, roles);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUserInTenant(
            UUID tenantId, UUID communityId, String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(tenantId, communityId, OPERATOR_ID));
        var sc = SecurityContextHolder.createEmptyContext();
        sc.setAuthentication(auth);
        return securityContext(sc);
    }
}
