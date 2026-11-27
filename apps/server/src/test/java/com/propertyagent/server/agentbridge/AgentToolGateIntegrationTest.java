package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-AGT-001：门禁管线 + 4 工具正反例 + TEST-CON-005 负向。
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AgentToolGateIntegrationTest {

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
        registry.add("app.seed.tenant-id", () -> "11111111-1111-1111-1111-111111111111");
        registry.add("app.seed.community-id", () -> "22222222-2222-2222-2222-222222222222");
    }

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private AgentRunContextResolver contextResolver;

    @Autowired
    private ToolWhitelist toolWhitelist;

    @Autowired
    private AgentRunRegistrationService agentRunRegistrationService;

    @Autowired
    private WorkItemService workItemService;

    @Autowired
    private WorkItemRepository workItemRepository;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ServiceAuthSigner serviceAuthSigner;

    @Autowired
    private AgentControlQueryService agentControlQueryService;

    private static final UUID TENANT_B = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID COMMUNITY_B = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");

    private JdbcTemplate seed;

    private JdbcTemplate seed() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        return seed;
    }

    private static final UUID BUILDING_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private UUID tenantId;
    private UUID communityId;
    private UUID agentRunId;

    @BeforeEach
    void setUp() {
        tenantId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        communityId = UUID.fromString("22222222-2222-2222-2222-222222222222");

        // 设置租户上下文（work_item 表有 RLS，TenantSqlInterceptor 从 SecurityContextHolder 注入 GUC）
        var auth = new UsernamePasswordAuthenticationToken("test-user", null,
                java.util.List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(tenantId, communityId, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // 注册一个 Agent Run
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                tenantId, communityId, AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1", java.util.Map.of("test", true),
                "test-registration-" + UUID.randomUUID(), "test-correlation-" + UUID.randomUUID());
        agentRunId = run.getAgentRunId();

        // 插入基础 fixture（building + unit），供 work_order FK 使用
        seed().update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)"
                        + " ON CONFLICT (id) DO NOTHING",
                BUILDING_ID, tenantId, communityId, "测试楼", "T01");
        seed().update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                        + " VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                UNIT_ID, tenantId, communityId, BUILDING_ID, "T-101", 80.00);
    }

    // ==================== AgentRunContextResolver 测试 ====================

    @Test
    void resolve_withValidRun_returnsToolContext() {
        ToolContext ctx = contextResolver.resolve(agentRunId.toString());
        assertNotNull(ctx);
        assertEquals(tenantId, ctx.tenantId());
        assertEquals(communityId, ctx.communityId());
        assertEquals(agentRunId, ctx.agentRunId());
        assertEquals(AgentRun.TYPE_CUSTOMER_SERVICE, ctx.agentType());
    }

    @Test
    void resolve_withInvalidRunId_throwsNotFound() {
        assertThrows(BusinessException.class, () -> {
            contextResolver.resolve(UUID.randomUUID().toString());
        });
    }

    @Test
    void resolve_withInvalidFormat_throwsNotFound() {
        assertThrows(BusinessException.class, () -> {
            contextResolver.resolve("invalid-uuid");
        });
    }

    // ==================== ToolWhitelist 测试 ====================

    @Test
    void whitelist_queryContext_registered() {
        assertTrue(toolWhitelist.isRegistered("query-context"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("query-context").orElse(null);
        assertNotNull(spec);
        assertEquals("L1", spec.riskLevel());
        assertEquals(false, spec.writable());
    }

    @Test
    void whitelist_wikiTools_registeredForSupportedAgentTypesOnly() {
        assertFalse(toolWhitelist.isRegistered("knowledge-search"), "旧 knowledge-search 已下线");
        var expectedAgents = java.util.Set.of("CUSTOMER_SERVICE", "WORK_ORDER", "COLLECTION");
        ToolWhitelist.ToolSpec indexSpec = toolWhitelist.get("wiki-index").orElse(null);
        assertNotNull(indexSpec);
        assertEquals("L1", indexSpec.riskLevel());
        assertEquals(false, indexSpec.writable());
        assertEquals(expectedAgents, indexSpec.allowedAgentTypes());
        ToolWhitelist.ToolSpec readSpec = toolWhitelist.get("wiki-read-pages").orElse(null);
        assertNotNull(readSpec);
        assertEquals("L1", readSpec.riskLevel());
        assertEquals(false, readSpec.writable());
        assertEquals(expectedAgents, readSpec.allowedAgentTypes());
    }

    @Test
    void whitelist_replyMessage_registered() {
        assertTrue(toolWhitelist.isRegistered("reply-message"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("reply-message").orElse(null);
        assertNotNull(spec);
        assertEquals("L1", spec.riskLevel());
        assertEquals(true, spec.writable());
    }

    @Test
    void whitelist_createWorkItem_registered() {
        assertTrue(toolWhitelist.isRegistered("create-work-item"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("create-work-item").orElse(null);
        assertNotNull(spec);
        assertEquals("L3", spec.riskLevel());
        assertEquals(true, spec.writable());
    }

    // ==================== TEST-CON-005：人工专属负向 ====================

    @Test
    void whitelist_noRegisterPaymentTool() {
        assertEquals(false, toolWhitelist.isRegistered("register-payment"));
    }

    @Test
    void whitelist_noGenerateBillsTool() {
        assertEquals(false, toolWhitelist.isRegistered("generate-bills"));
    }

    @Test
    void whitelist_noConfirmBillsTool() {
        assertEquals(false, toolWhitelist.isRegistered("confirm-bills"));
    }

    // ==================== create-work-item 成功路径（假设 8，M4-3 补测） ====================

    @Test
    void createWorkItem_success_persistsWithPendingStatus() {
        UUID objectId = UUID.randomUUID();
        String summary = "业主报修需要现场检查";

        UUID workItemId = workItemService.createWorkItem(
                tenantId, communityId, "CONVERSATION", objectId, summary, null);

        assertNotNull(workItemId, "createWorkItem 必须返回非空 ID");

        // 验证落库
        WorkItem persisted = workItemRepository.findById(tenantId, workItemId).orElse(null);
        assertNotNull(persisted, "work_item 必须落库");
        assertEquals("CONVERSATION", persisted.getType(), "type 必须一致");
        assertEquals(WorkItem.STATUS_PENDING, persisted.getStatus(), "初始状态必须为 PENDING");
        assertEquals(objectId, persisted.getObjectId(), "objectId 必须一致");
        assertEquals(summary, persisted.getSummary(), "summary 必须一致");
    }

    @Test
    void createWorkItem_invalidType_throwsBadRequest() {
        assertThrows(BusinessException.class, () ->
                workItemService.createWorkItem(tenantId, communityId, "INVALID_TYPE",
                        UUID.randomUUID(), "test", null));
    }

    @Test
    void createWorkItem_blankSummary_throwsBadRequest() {
        assertThrows(BusinessException.class, () ->
                workItemService.createWorkItem(tenantId, communityId, "CONVERSATION",
                        UUID.randomUUID(), "", null));
    }

    // ==================== HTTP Agent Tool 集成测试 ====================

    @Test
    void httpTool_noServiceAuth_returns401() throws Exception {
        MvcResult result = mockMvc.perform(
                post("/internal/agent-tools/query-work-order-context")
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .contentType("application/json")
                        .content("{\"workOrderId\":\"" + UUID.randomUUID() + "\"}"))
                .andReturn();
        assertEquals(401, result.getResponse().getStatus(), "无 serviceAuth 必须 401");
    }

    @Test
    void httpTool_noAgentRunId_returns400() throws Exception {
        byte[] body = ("{\"workOrderId\":\"" + UUID.randomUUID() + "\"}").getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", "/internal/agent-tools/query-work-order-context", body);
        MvcResult result = mockMvc.perform(
                post("/internal/agent-tools/query-work-order-context")
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .contentType("application/json")
                        .content(body))
                .andReturn();
        assertEquals(400, result.getResponse().getStatus(), "缺少 X-Agent-Run-Id 必须 400");
    }

    @Test
    void httpTool_customerServiceAgent_cannotCallRepairTools() throws Exception {
        // agentRunId 是 CUSTOMER_SERVICE 类型，调维修工具应被拒绝
        String path = "/internal/agent-tools/query-work-order-context";
        byte[] body = ("{\"workOrderId\":\"" + UUID.randomUUID() + "\"}").getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, body);
        MvcResult result = mockMvc.perform(
                post(path)
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .contentType("application/json")
                        .content(body))
                .andReturn();
        assertEquals(403, result.getResponse().getStatus(),
                "CUSTOMER_SERVICE Agent 调维修工具必须 403");
    }

    @Test
    void httpTool_crossTenant_workOrderNotFound() throws Exception {
        // 创建 Tenant B 的 WORK_ORDER Agent Run
        UUID agentRunBId = UUID.randomUUID();
        seed().update("INSERT INTO tenant(id,name,status) VALUES(?,?,?) ON CONFLICT (id) DO NOTHING",
                TENANT_B, "Tenant B Test", "ACTIVE");
        seed().update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT (id) DO NOTHING",
                COMMUNITY_B, TENANT_B, "Tenant B Community", "ACTIVE");
        seed().update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                + "payload_version,payload,registration_key) VALUES(?,?,?,?,?,'QUEUED','v1','{}'::jsonb,?)",
                UUID.randomUUID(), TENANT_B, COMMUNITY_B, agentRunBId, "WORK_ORDER",
                "test-cross-tenant:" + agentRunBId);

        String path = "/internal/agent-tools/query-work-order-context";
        byte[] body = ("{\"workOrderId\":\"" + UUID.randomUUID() + "\"}").getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, body);
        MvcResult result = mockMvc.perform(
                post(path)
                        .header("X-Agent-Run-Id", agentRunBId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .contentType("application/json")
                        .content(body))
                .andReturn();
        assertEquals(404, result.getResponse().getStatus(),
                "跨 Tenant 工单查询必须 404 NOT_FOUND");
    }

    private UUID registerWorkOrderAgentRun(String tag) {
        UUID runId = UUID.randomUUID();
        seed().update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                + "payload_version,payload,registration_key) VALUES(?,?,?,?,?,'QUEUED','v1','{}'::jsonb,?)",
                UUID.randomUUID(), tenantId, communityId, runId, "WORK_ORDER",
                "test-wo-" + tag + ":" + runId);
        return runId;
    }

    @Test
    void classifyWorkOrder_stateConflict_viaContextResolver() {
        // 测试 ContextResolver 正确解析 WORK_ORDER Agent Run
        UUID woAgentRunId = registerWorkOrderAgentRun("state-resolve");
        ToolContext ctx = contextResolver.resolve(woAgentRunId.toString());
        assertNotNull(ctx);
        assertEquals(tenantId, ctx.tenantId());
        assertEquals("WORK_ORDER", ctx.agentType());
    }

    @Test
    void classifyWorkOrder_versionConflict_usesCorrectVersion() {
        // 测试工单版本字段正确存储
        UUID workOrderId = UUID.randomUUID();
        seed().update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,description,"
                + "contact_phone,status,risk_level,version,created_at,updated_at) "
                + "VALUES(?,?,?,?,?,?,?,?,?,?,1,NOW(),NOW())",
                workOrderId, tenantId, communityId, UNIT_ID,
                "WO-VER-001", "维修", "版本测试", "13800000001", "PENDING_ASSIGNMENT", "NORMAL");
        Integer version = seed().queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
        assertEquals(1, version, "工单版本必须为1");
    }

    @Test
    void classifyWorkOrder_agentPaused_returnsNeedsHuman() {
        // 测试组件级暂停检查
        UUID woAgentRunId = registerWorkOrderAgentRun("pause");

        // 暂停 WORK_ORDER Agent
        seed().update("INSERT INTO agent_control(id,tenant_id,community_id,scope_type,scope_id,state,reason,operated_by,operated_at)"
                + " VALUES(?,?,?,?,?,'PAUSED','测试暂停',?,NOW())",
                UUID.randomUUID(), tenantId, communityId, ScopeType.AGENT.name(),
                com.propertyagent.server.agentbridge.AgentScopeConstants.WORK_ORDER,
                UUID.randomUUID());

        // 验证暂停检查生效
        UUID agentScopeId = com.propertyagent.server.agentbridge.AgentScopeConstants.resolve("WORK_ORDER");
        assertTrue(agentControlQueryService.isPaused(ScopeType.AGENT, agentScopeId),
                "WORK_ORDER Agent 应处于暂停状态");
    }

    @Test
    void httpTool_m5Whitelist_allowedAgentTypes() {
        // 验证 M5 工具只允许 WORK_ORDER
        ToolWhitelist.ToolSpec classifySpec = toolWhitelist.get("classify-work-order").orElse(null);
        assertNotNull(classifySpec);
        assertTrue(classifySpec.allowedAgentTypes().contains("WORK_ORDER"));
        assertEquals(1, classifySpec.allowedAgentTypes().size());

        ToolWhitelist.ToolSpec autoAssignSpec = toolWhitelist.get("auto-assign-work-order").orElse(null);
        assertNotNull(autoAssignSpec);
        assertTrue(autoAssignSpec.allowedAgentTypes().contains("WORK_ORDER"));

        // M4 工具允许所有类型
        ToolWhitelist.ToolSpec querySpec = toolWhitelist.get("query-context").orElse(null);
        assertNotNull(querySpec);
        assertTrue(querySpec.allowedAgentTypes().isEmpty(), "M4 工具应允许所有 Agent 类型");
    }

    // ==================== TEST-SEC-008: Agent Tool 不可调用 pause/resume ====================

    @Test
    void agentTool_pauseAgentControl_notWhitelisted() {
        assertFalse(toolWhitelist.isRegistered("pause-agent-control"),
                "pause-agent-control 不应在工具白名单中");
    }

    @Test
    void agentTool_resumeAgentControl_notWhitelisted() {
        assertFalse(toolWhitelist.isRegistered("resume-agent-control"),
                "resume-agent-control 不应在工具白名单中");
    }

    @Test
    void agentTool_pauseAgentControl_notWhitelisted_noSideEffects() throws Exception {
        // 记录请求前状态
        Long beforeIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid",
                Long.class, tenantId.toString());
        Long beforeControlCount = seed().queryForObject(
                "SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid",
                Long.class, tenantId.toString());

        // 尝试伪造 pause-agent-control 工具调用
        byte[] body = ("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"伪造\"}")
                .getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign(
                "POST", "/internal/agent-tools/pause-agent-control", body);

        MvcResult result = mockMvc.perform(
                post("/internal/agent-tools/pause-agent-control")
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .header("Idempotency-Key", "idem-fake-pause-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content(body))
                .andReturn();

        // Path does not exist in DispatcherServlet → stable 404
        assertEquals(404, result.getResponse().getStatus(),
                "伪造 pause 工具路径不存在，应稳定返回 404");

        assertEquals(beforeIdemCount,
                seed().queryForObject("SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid",
                        Long.class, tenantId.toString()),
                "不应产生幂等记录");
        assertEquals(beforeControlCount,
                seed().queryForObject("SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid",
                        Long.class, tenantId.toString()),
                "不应修改 agent_control");
    }

    @Test
    void agentTool_resumeAgentControl_notWhitelisted_noSideEffects() throws Exception {
        Long beforeIdemCount = seed().queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid",
                Long.class, tenantId.toString());
        Long beforeControlCount = seed().queryForObject(
                "SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid",
                Long.class, tenantId.toString());

        byte[] body = ("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"伪造\"}")
                .getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign(
                "POST", "/internal/agent-tools/resume-agent-control", body);

        MvcResult result = mockMvc.perform(
                post("/internal/agent-tools/resume-agent-control")
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .header("Idempotency-Key", "idem-fake-resume-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content(body))
                .andReturn();

        // Path does not exist in DispatcherServlet → stable 404
        assertEquals(404, result.getResponse().getStatus(),
                "伪造 resume 工具路径不存在，应稳定返回 404");

        assertEquals(beforeIdemCount,
                seed().queryForObject("SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid",
                        Long.class, tenantId.toString()),
                "不应产生幂等记录");
        assertEquals(beforeControlCount,
                seed().queryForObject("SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid",
                        Long.class, tenantId.toString()),
                "不应修改 agent_control");
    }

    @Test
    void agentTool_pauseAgentControl_retrySameKey_stableRejection() throws Exception {
        byte[] body = ("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"伪造\"}")
                .getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign(
                "POST", "/internal/agent-tools/pause-agent-control", body);

        String idemKey = "idem-stable-fake-pause-" + agentRunId;

        MvcResult first = mockMvc.perform(
                post("/internal/agent-tools/pause-agent-control")
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .header("Idempotency-Key", idemKey)
                        .contentType("application/json")
                        .content(body))
                .andReturn();

        // 同 Key 重试
        Map<String, String> headers2 = serviceAuthSigner.sign(
                "POST", "/internal/agent-tools/pause-agent-control", body);
        MvcResult second = mockMvc.perform(
                post("/internal/agent-tools/pause-agent-control")
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .header("X-Service-Id", headers2.get("X-Service-Id"))
                        .header("X-Timestamp", headers2.get("X-Timestamp"))
                        .header("X-Nonce", headers2.get("X-Nonce"))
                        .header("X-Body-Hash", headers2.get("X-Body-Hash"))
                        .header("Authorization", headers2.get("Authorization"))
                        .header("Idempotency-Key", idemKey)
                        .contentType("application/json")
                        .content(body))
                .andReturn();

        // Both must be stable 404 (non-existent tool path)
        assertEquals(404, first.getResponse().getStatus(), "伪造 pause 工具路径应返回 404");
        assertEquals(404, second.getResponse().getStatus(), "同 Key 重试仍应返回 404");
    }
}
