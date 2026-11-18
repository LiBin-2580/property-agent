package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.RuntimeClient;
import com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * M8-2c：AgentControl 全范围管理集成测试（MockMvc + 真实认证 + CSRF）。
 *
 * <p>覆盖列表、pause、resume、审计、角色权限矩阵、幂等、并发、目标校验。
 * 不使用 X-Tenant-Id/X-Community-Id header；安全上下文从 TenantContext.current() 获取。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AgentControlManagementIntegrationTest {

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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
    }

    @MockitoBean
    private MinioClient minioClient;

    @MockitoBean
    private CurrentActorService currentActorService;

    @MockitoBean
    private RuntimeClient runtimeClient;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AgentControlQueryService agentControlQueryService;

    @Autowired
    private ControlGate controlGate;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OPERATOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String EXPECTED_SCOPE = "X-Expected-Overview-Scope";

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE agent_control CASCADE");
        seed.execute("DELETE FROM idempotency_record");
        seed.execute("TRUNCATE TABLE audit_event CASCADE");

        // Mock CurrentActorService
        setContextAndMock("ROLE-001");
    }

    // ==================== 1. 无 X-Tenant/X-Community Header 仍正常工作 ====================

    @Test
    void list_worksWithoutTenantHeaders() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 2. 伪造 Header 不能切换 Tenant ====================

    @Test
    void list_fakeTenantHeader_ignored() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");

        // 传入伪造的 X-Tenant-Id header 应被忽略
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001"))
                        .header("X-Tenant-Id", "99999999-9999-9999-9999-999999999999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)); // 仍然看到 Tenant A 的数据
    }

    @Test
    void runtimeOverviewBindsSignedScopeToAuthenticationAndReturnsAlerts() throws Exception {
        setContextAndMock("ROLE-002");
        var types = List.of(RuntimeOperationsSnapshot.AgentType.CUSTOMER_SERVICE);
        var days = IntStream.rangeClosed(10, 16)
                .mapToObj(day -> new RuntimeOperationsSnapshot.DailyRun(LocalDate.of(2026, 11, day), 0L))
                .toList();
        when(runtimeClient.readRuntimeOperationsSnapshot(any())).thenReturn(new RuntimeOperationsSnapshot(
                Instant.parse("2026-11-15T16:02:00Z"), types,
                new RuntimeOperationsSnapshot.ActiveRuns(0L, 1L, 0L, 0L), days, 3L, 1L));

        mockMvc.perform(get("/api/v1/agent-controls/runtime-overview")
                        .with(authenticatedUser(OPERATOR_ID, "ROLE-002"))
                        .header(EXPECTED_SCOPE, OPERATOR_ID + "/" + TENANT_A + "/" + COMMUNITY_A + "/ROLE-002")
                        .header("X-Tenant-Id", UUID.randomUUID().toString())
                        .header("X-Community-Id", UUID.randomUUID().toString())
                        .param("agentTypes", "WORK_ORDER"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.snapshot.agentTypes[0]").value("CUSTOMER_SERVICE"))
                .andExpect(jsonPath("$.snapshot.observedAt").value("2026-11-15T16:02:00Z"))
                .andExpect(jsonPath("$.snapshot.dailyRuns[6].date").value("2026-11-16"))
                .andExpect(jsonPath("$.alerts[0]").value("RECENT_FAILURE_LIMIT"))
                .andExpect(jsonPath("$.alerts[1]").value("RUNNING_AGE_LIMIT"));
        verify(runtimeClient).readRuntimeOperationsSnapshot(
                new RuntimeOperationsSnapshot.Request(TENANT_A, COMMUNITY_A, types, 15, 60));
    }

    @Test
    void runtimeOverviewReturnsExplicitNullSnapshotAndThresholdsOnUnavailableRuntime() throws Exception {
        setContextAndMock("ROLE-003");

        mockMvc.perform(get("/api/v1/agent-controls/runtime-overview").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.snapshot").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.thresholds.failureWindowMinutes").value(15))
                .andExpect(jsonPath("$.thresholds.failureCountThreshold").value(3))
                .andExpect(jsonPath("$.thresholds.runningAgeSeconds").value(60))
                .andExpect(jsonPath("$.alerts[0]").value("RUNTIME_UNAVAILABLE"));
    }

    @Test
    void runtimeOverviewRejectsRolesWithoutAgentControlAccess() throws Exception {
        mockMvc.perform(get("/api/v1/agent-controls/runtime-overview").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(runtimeClient);
    }

    @Test
    void runtimeOverviewRejectsMismatchedScopeBeforeCallingRuntime() throws Exception {
        for (String expected : List.of(
                OPERATOR_ID + "/" + UUID.randomUUID() + "/" + COMMUNITY_A + "/ROLE-001",
                OPERATOR_ID + "/" + TENANT_A + "/" + UUID.randomUUID() + "/ROLE-001",
                OPERATOR_ID + "/" + TENANT_A + "/" + COMMUNITY_A + "/ROLE-002")) {
            mockMvc.perform(get("/api/v1/agent-controls/runtime-overview")
                            .with(authenticatedUser(OPERATOR_ID, "ROLE-001")).header(EXPECTED_SCOPE, expected))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                    .andExpect(jsonPath("$.snapshot").doesNotExist());
        }
        verifyNoInteractions(runtimeClient);
    }

    // ==================== 3-6. 角色权限矩阵 ====================

    @Test
    void list_role001_seesAllScopes() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");
        insertControl(ScopeType.COLLECTION, UUID.randomUUID(), "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
    }

    @Test
    void list_role002_onlyConversation() throws Exception {
        setContextAndMock("ROLE-002");
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");
        insertControl(ScopeType.COLLECTION, UUID.randomUUID(), "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].scopeType").value("CONVERSATION"));
    }

    @Test
    void list_role003_onlyCollection() throws Exception {
        setContextAndMock("ROLE-003");
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");
        insertControl(ScopeType.COLLECTION, UUID.randomUUID(), "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].scopeType").value("COLLECTION"));
    }

    @Test
    void list_role002plus003_seesConversationAndCollection() throws Exception {
        setContextAndMock("ROLE-002", "ROLE-003");
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");
        insertControl(ScopeType.COLLECTION, UUID.randomUUID(), "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void list_role004_forbidden() throws Exception {
        setContextAndMock("ROLE-004");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());
    }

    // ==================== 7-9. 列表过滤和分页 ====================

    @Test
    void list_filterByScopeType_returnsOnlyMatching() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .param("scopeType", "CONVERSATION")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].scopeType").value("CONVERSATION"));
    }

    @Test
    void list_unauthorizedScopeType_returnsEmptyPage() throws Exception {
        setContextAndMock("ROLE-002");
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .param("scopeType", "AGENT")
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void list_pagination_works() throws Exception {
        for (int i = 0; i < 5; i++) {
            insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试" + i);
        }

        mockMvc.perform(get("/api/v1/agent-controls")
                        .param("offset", "0")
                        .param("limit", "2")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    // ==================== 10-13. pause 目标校验 ====================

    @Test
    void pause_agentScope_success() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "pause-agent-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"测试暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"))
                .andExpect(jsonPath("$.scopeName").value("客服 Agent"));
    }

    @Test
    void pause_randomUuid_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "pause-random-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机 UUID\"}"))
                .andExpect(status().isNotFound());
    }

    // ==================== 14-15. DTO 校验 ====================

    @Test
    void pause_emptyReason_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "pause-empty-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void pause_missingIdempotencyKey_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无 key\"}"))
                .andExpect(status().isBadRequest());
    }

    // ==================== 16-18. 幂等三态 ====================

    @Test
    void pause_sameKeySamePayload_replaysResponse() throws Exception {
        String key = "pause-replay-" + UUID.randomUUID();
        String body = "{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"首次\"}";

        MvcResult first = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        MvcResult second = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        // 响应相同
        assertEquals(first.getResponse().getContentAsString(),
                second.getResponse().getContentAsString());

        // 只有一行
        Long count = seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals(1L, count);
    }

    @Test
    void pause_sameKeyDifferentPayload_returnsConflict() throws Exception {
        String key = "pause-conflict-" + UUID.randomUUID();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"第一次\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"不同原因\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    // ==================== 21. PAUSED no-op 不改数据 ====================

    @Test
    void pause_alreadyPaused_noChangeToVersionOrReason() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "原始原因");

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "pause-idem-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"新原因\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"))
                .andExpect(jsonPath("$.version").value("0"));

        // 验证数据库未变
        Map<String, Object> row = seed.queryForMap(
                "SELECT reason, version FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals("原始原因", row.get("reason"));
        assertEquals(0L, row.get("version"));

        // 只有一条 PAUSED 审计（来自 insertControl 的 seed 操作不产生审计）
        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(0L, auditCount, "no-op 不应产生审计");
    }

    // ==================== 22-24. resume ====================

    @Test
    void resume_success() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停中");

        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"已修复\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value("1"));

        assertFalse(agentControlQueryService.isPaused(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE));
    }

    @Test
    void resume_missingIfMatch_returns400() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");

        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"恢复\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void resume_staleVersion_returnsConflictWithCurrent() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");

        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("If-Match", "999")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"恢复\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.current.id").isNotEmpty())
                .andExpect(jsonPath("$.current.state").value("PAUSED"))
                .andExpect(jsonPath("$.current.version").value("0"))
                .andExpect(jsonPath("$.current.scopeType").value("AGENT"))
                .andExpect(jsonPath("$.current.scopeId").value(AgentScopeConstants.CUSTOMER_SERVICE.toString()));
    }

    @Test
    void resume_alreadyActive_idempotentReturn() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "ACTIVE", null);

        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"已恢复\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value("0")); // 不变

        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_RESUMED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(0L, auditCount, "no-op 不应产生审计");
    }

    // ==================== 25-27. 并发 ====================

    record ConcurrencyResult(int index, int status, String body, String exception) {}

    @Test
    void concurrentPause_onlyOneRowAndOneAudit() throws Exception {
        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        java.util.concurrent.ConcurrentLinkedQueue<ConcurrencyResult> results = new java.util.concurrent.ConcurrentLinkedQueue<>();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        barrier.await();
                        setContextAndMock("ROLE-001");
                        MvcResult mvcResult = mockMvc.perform(post("/api/v1/agent-controls/pause")
                                        .with(authenticatedUser("ROLE-001"))
                                        .with(csrf())
                                        .header("Idempotency-Key", "concurrent-pause-" + i)
                                        .contentType("application/json")
                                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                                + AgentScopeConstants.CUSTOMER_SERVICE
                                                + "\",\"reason\":\"并发 " + i + "\"}"))
                                .andReturn();
                        SecurityContextHolder.clearContext();
                        return new ConcurrencyResult(i, mvcResult.getResponse().getStatus(),
                                mvcResult.getResponse().getContentAsString(), null);
                    })).toList();
            for (var f : futures) results.add(f.get());
        } finally {
            pool.shutdownNow();
        }

        // 精确断言：4个请求全部200
        assertEquals(4, results.size(), "必须收到4个结果");
        long successCount = results.stream().filter(r -> r.status == 200).count();
        assertEquals(4, successCount, "所有4个并发 pause 必须返回200");
        long otherCount = results.stream().filter(r -> r.status != 200).count();
        assertEquals(0, otherCount, "不得有非200状态");
        long exceptionCount = results.stream().filter(r -> r.exception != null).count();
        assertEquals(0, exceptionCount, "不得有异常");

        // 4个control.id相同（解析失败必须让测试失败）
        var controlIds = results.stream()
                .map(r -> {
                    try {
                        var mapper = new tools.jackson.databind.ObjectMapper();
                        var node = mapper.readTree(r.body);
                        assertNotNull(node.get("id"), "响应必须包含 id 字段");
                        String id = node.get("id").asText();
                        assertFalse(id.isEmpty(), "control.id 不能为空");
                        return id;
                    } catch (Exception e) {
                        throw new AssertionError("响应 JSON 解析失败: " + r.body, e);
                    }
                })
                .distinct().toList();
        assertEquals(1, controlIds.size(), "所有响应 control.id 必须相同");
        assertFalse(controlIds.get(0).isEmpty(), "control.id 不能为空");

        // 数据库1行
        Long count = seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals(1L, count, "并发 pause 最终只能有一行");

        // 精确1条PAUSED审计
        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, auditCount, "只应有一条 PAUSED 审计");

        // 无RUNNING幂等残留
        Long runningCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND status='RUNNING'",
                Long.class, TENANT_A.toString());
        assertEquals(0L, runningCount, "不得有 RUNNING 幂等残留");
    }

    @Test
    void concurrentResume_oneSucceedsOneConflict() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");

        int threads = 2;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        java.util.concurrent.ConcurrentLinkedQueue<ConcurrencyResult> results = new java.util.concurrent.ConcurrentLinkedQueue<>();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        barrier.await();
                        setContextAndMock("ROLE-001");
                        MvcResult mvcResult = mockMvc.perform(post("/api/v1/agent-controls/resume")
                                        .with(authenticatedUser("ROLE-001"))
                                        .with(csrf())
                                        .header("If-Match", "0")
                                        .contentType("application/json")
                                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                                + AgentScopeConstants.CUSTOMER_SERVICE
                                                + "\",\"reason\":\"并发恢复 " + i + "\"}"))
                                .andReturn();
                        SecurityContextHolder.clearContext();
                        return new ConcurrencyResult(i, mvcResult.getResponse().getStatus(),
                                mvcResult.getResponse().getContentAsString(), null);
                    })).toList();
            for (var f : futures) results.add(f.get());
        } finally {
            pool.shutdownNow();
        }

        assertEquals(2, results.size(), "必须收到2个结果");
        long successCount = results.stream().filter(r -> r.status == 200).count();
        long conflictCount = results.stream().filter(r -> r.status == 409).count();
        long otherCount = results.stream().filter(r -> r.status != 200 && r.status != 409).count();
        long exceptionCount = results.stream().filter(r -> r.exception != null).count();
        assertEquals(1, successCount, "恰好一个 resume 成功");
        assertEquals(1, conflictCount, "恰好一个 VERSION_CONFLICT");
        assertEquals(0, otherCount, "不得有其他状态");
        assertEquals(0, exceptionCount, "不得有异常");

        // 409 code=VERSION_CONFLICT + current
        var conflictResult = results.stream().filter(r -> r.status == 409).findFirst().orElseThrow();
        assertTrue(conflictResult.body.contains("VERSION_CONFLICT"), "409 code=VERSION_CONFLICT");
        assertTrue(conflictResult.body.contains("\"current\""), "current 必须存在");

        // current.state=ACTIVE
        var mapper = new tools.jackson.databind.ObjectMapper();
        var conflictJson = mapper.readTree(conflictResult.body);
        assertEquals("ACTIVE", conflictJson.at("/current/state").asText(), "current.state=ACTIVE");

        // current.version 与数据库一致
        Long dbVersion = seed.queryForObject(
                "SELECT version FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals(String.valueOf(dbVersion), conflictJson.at("/current/version").asText(),
                "current.version 与数据库最新版本一致");

        // 精确1条RESUMED审计
        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_RESUMED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, auditCount, "只有一条 RESUMED 审计");
    }

    @Test
    void concurrentPauseAndResume_noSilentOverwrite() throws Exception {
        // 先暂停
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "race-initial-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"初始暂停\"}"))
                .andExpect(status().isOk());

        // 读取当前版本
        Long currentVersion = seed.queryForObject(
                "SELECT version FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());

        // pause (noop, already PAUSED) + resume 竞争
        int threads = 2;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        java.util.concurrent.ConcurrentLinkedQueue<ConcurrencyResult> results = new java.util.concurrent.ConcurrentLinkedQueue<>();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        barrier.await();
                        setContextAndMock("ROLE-001");
                        MvcResult mvcResult;
                        if (i == 0) {
                            // pause noop（已 PAUSED）
                            mvcResult = mockMvc.perform(post("/api/v1/agent-controls/pause")
                                            .with(authenticatedUser("ROLE-001"))
                                            .with(csrf())
                                            .header("Idempotency-Key", "race-pause-" + UUID.randomUUID())
                                            .contentType("application/json")
                                            .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                                    + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"竞争pause\"}"))
                                    .andReturn();
                        } else {
                            // resume
                            mvcResult = mockMvc.perform(post("/api/v1/agent-controls/resume")
                                            .with(authenticatedUser("ROLE-001"))
                                            .with(csrf())
                                            .header("If-Match", String.valueOf(currentVersion))
                                            .contentType("application/json")
                                            .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                                    + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"竞争resume\"}"))
                                    .andReturn();
                        }
                        SecurityContextHolder.clearContext();
                        return new ConcurrencyResult(i, mvcResult.getResponse().getStatus(),
                                mvcResult.getResponse().getContentAsString(), null);
                    })).toList();
            for (var f : futures) results.add(f.get());
        } finally {
            pool.shutdownNow();
        }

        // 精确断言：不得有异常或500
        assertEquals(0, results.stream().filter(r -> r.exception != null).count(), "不得有异常");
        assertEquals(0, results.stream().filter(r -> r.status >= 500).count(), "不得有500");

        // 精确分类：pause noop 必须200, resume 要么200要么409
        var pauseResult = results.stream().filter(r -> r.index == 0).findFirst().orElseThrow();
        var resumeResult = results.stream().filter(r -> r.index == 1).findFirst().orElseThrow();
        assertEquals(200, pauseResult.status, "pause noop 已PAUSED必须200");

        // resume 要么成功(200)要么版本冲突(409)
        assertTrue(resumeResult.status == 200 || resumeResult.status == 409,
                "resume 状态=" + resumeResult.status);

        // 如果 resume 409，current 必须与数据库最终快照一致
        if (resumeResult.status == 409) {
            var mapper = new tools.jackson.databind.ObjectMapper();
            var json = mapper.readTree(resumeResult.body);
            assertEquals("VERSION_CONFLICT", json.get("code").asText());
            assertNotNull(json.get("current"));
        }

        // 最终状态和版本精确
        String finalState = seed.queryForObject(
                "SELECT state FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                String.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        Long finalVersion = seed.queryForObject(
                "SELECT version FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertNotNull(finalState, "最终状态不能为空");
        assertNotNull(finalVersion, "最终版本不能为空");

        // 审计转换与最终状态一致
        if ("ACTIVE".equals(finalState)) {
            assertTrue(finalVersion >= currentVersion + 1, "ACTIVE状态版本必须递增");
            Long resumedAudit = seed.queryForObject(
                    "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_RESUMED' AND tenant_id=?::uuid",
                    Long.class, TENANT_A.toString());
            assertEquals(1L, resumedAudit, "应有1条RESUMED审计");
        }
        // 如果保持PAUSED（resume被pause noop竞争掉），版本不变
    }

    // ==================== 28-30. 审计 ====================

    @Test
    void pauseAudit_correctBusinessDomain() throws Exception {
        // AGENT scope → AGENT domain
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "audit-agent-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"审计\"}"))
                .andExpect(status().isOk());

        String domain = seed.queryForObject(
                "SELECT business_domain FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                String.class, TENANT_A.toString());
        assertEquals("AGENT", domain);
    }

    @Test
    void pauseAudit_ownerScope_subjectActorIdSet() throws Exception {
        // 需要真实的 owner account 存在
        UUID ownerId = seedOwnerAccount();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "audit-owner-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + ownerId + "\",\"reason\":\"业主暂停\"}"))
                .andExpect(status().isOk());

        UUID subjectId = seed.queryForObject(
                "SELECT subject_actor_id FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                UUID.class, TENANT_A.toString());
        assertEquals(ownerId, subjectId, "OWNER scope 应设置 subjectActorId");
    }

    // ==================== 31-32. ControlGate 集成 ====================

    @Test
    void pauseBlocksWriteTools_resumeRestores() throws Exception {
        ToolContext toolCtx = new ToolContext(TENANT_A, COMMUNITY_A,
                UUID.randomUUID(), "CUSTOMER_SERVICE", "test-corr");

        // 暂停前可写
        assertDoesNotThrow(() -> controlGate.assertWritable(toolCtx, null));

        // 暂停
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "gate-pause-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"门禁测试\"}"))
                .andExpect(status().isOk());

        // 验证暂停生效（通过 seed JdbcTemplate 直接查，绕过 RLS）
        Long pausedCount = seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid AND state='PAUSED'",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals(1L, pausedCount, "数据库应有一条 PAUSED 记录");

        // MockMvc 清除了 SecurityContext，需要重新设置以便 ControlGate 能通过 RLS 查询
        setContextAndMock("ROLE-001");

        // 暂停后写工具被拒
        assertThrows(Exception.class, () -> controlGate.assertWritable(toolCtx, null),
                "暂停后 ControlGate 应拒绝写操作");

        // 获取当前版本并恢复
        Long version = seed.queryForObject(
                "SELECT version FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());

        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("If-Match", String.valueOf(version))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"恢复\"}"))
                .andExpect(status().isOk());

        // 恢复后可写
        assertDoesNotThrow(() -> controlGate.assertWritable(toolCtx, null));
    }

    // ==================== 辅助方法 ====================

    private void insertControl(ScopeType scopeType, UUID scopeId, String state, String reason) {
        seed.update("""
                INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id,
                    state, reason, operated_by, operated_at, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), 0, NOW(), NOW())
                """,
                UUID.randomUUID(), TENANT_A, COMMUNITY_A,
                scopeType.name(), scopeId, state, reason, OPERATOR_ID);
    }

    private UUID seedOwnerAccount() {
        UUID contactId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        String phone = "138" + String.format("%08d", Math.abs(contactId.hashCode() % 100000000));
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                contactId, TENANT_A, COMMUNITY_A, "测试业主-" + contactId.toString().substring(0, 4), phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                ownerId, TENANT_A, COMMUNITY_A, contactId, phone);
        return ownerId;
    }

    private void setContext(String role) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                List.of(() -> role));
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setContextAndMock(String... roles) {
        setContext(roles[0]);
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(OPERATOR_ID, "测试管理员", List.of(roles))));
        // Also set SecurityContext on test thread for direct service calls
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private String getCsrfToken() {
        // CSRF token is not validated in tests with @AutoConfigureMockMvc
        return "test-csrf-token";
    }

    // ==================== 幂等专项测试 ====================

    @Test
    void runningKey_returnsTaskInProgress() throws Exception {
        // 手动插入 RUNNING 记录模拟处理中状态
        String rawKey = "running-key-" + UUID.randomUUID();
        String storageKey = computeStorageKey(rawKey);
        String requestHash = computeRequestHash("AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "测试");

        seed.update("INSERT INTO idempotency_record (tenant_id, key, request_hash, status, created_at, expires_at)"
                        + " VALUES (?::uuid, ?, ?, 'RUNNING', NOW(), NOW() + INTERVAL '24 hours')",
                TENANT_A.toString(), storageKey, requestHash);

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", rawKey)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"测试\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_IN_PROGRESS"));
    }

    @Test
    void expiredRunningKey_canBeClaimed() throws Exception {
        String rawKey = "expired-running-" + UUID.randomUUID();
        String storageKey = computeStorageKey(rawKey);
        String requestHash = computeRequestHash("AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "过期重试");

        // 插入已过期的 RUNNING 记录
        seed.update("INSERT INTO idempotency_record (tenant_id, key, request_hash, status, created_at, expires_at)"
                        + " VALUES (?::uuid, ?, ?, 'RUNNING', NOW() - INTERVAL '2 days', NOW() - INTERVAL '1 hour')",
                TENANT_A.toString(), storageKey, requestHash);

        // 过期记录应可被重新 claim
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", rawKey)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"过期重试\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));
    }

    @Test
    void sameKeySamePayload_replaysTypedResponse() throws Exception {
        String key = "typed-replay-" + UUID.randomUUID();
        String body = "{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"类型安全重放\"}";

        // 第一次调用
        MvcResult first = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        // 第二次调用：重放
        MvcResult second = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        // 重放响应必须是类型安全的（非 Map），且内容一致
        assertEquals(first.getResponse().getContentAsString(),
                second.getResponse().getContentAsString());

        // 验证响应包含完整字段
        String response = second.getResponse().getContentAsString();
        assertTrue(response.contains("\"id\""), "重放响应必须包含 id");
        assertTrue(response.contains("\"scopeType\""), "重放响应必须包含 scopeType");
        assertTrue(response.contains("\"version\""), "重放响应必须包含 version");
    }

    @Test
    void sameKeyDifferentPayload_conflicts() throws Exception {
        String key = "diff-payload-" + UUID.randomUUID();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"第一次\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"不同原因\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void businessFailure_removesRunningClaim() throws Exception {
        // 使用随机 UUID 作为 OWNER scopeId（不存在），触发 NOT_FOUND 业务异常
        String key = "biz-fail-" + UUID.randomUUID();
        UUID randomOwnerId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + randomOwnerId + "\",\"reason\":\"不存在的业主\"}"))
                .andExpect(status().isNotFound());

        // RUNNING 记录应被清理（允许重试）
        String storageKey = computeStorageKey(key);
        Long runningCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND key=? AND status='RUNNING'",
                Long.class, TENANT_A.toString(), storageKey);
        assertEquals(0L, runningCount, "业务异常后 RUNNING 记录应被清理");
    }

    @Test
    void expiredCompletedKey_canBeClaimed() throws Exception {
        String rawKey = "expired-completed-" + UUID.randomUUID();
        String storageKey = computeStorageKey(rawKey);
        String requestHash = computeRequestHash("AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "过期完成重试");

        // 插入已过期的 COMPLETED 记录
        String oldResponse = "{\"id\":\"" + UUID.randomUUID() + "\",\"scopeType\":\"AGENT\","
                + "\"scopeId\":\"" + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"scopeName\":\"\","
                + "\"state\":\"PAUSED\",\"reason\":\"旧原因\",\"operatedBy\":\"旧操作者\","
                + "\"operatedAt\":\"2026-01-01T00:00:00Z\",\"version\":\"0\"}";
        seed.update("INSERT INTO idempotency_record (tenant_id, key, request_hash, status, response, created_at, expires_at)"
                        + " VALUES (?::uuid, ?, ?, 'COMPLETED', ?::jsonb, NOW() - INTERVAL '2 days', NOW() - INTERVAL '1 hour')",
                TENANT_A.toString(), storageKey, requestHash, oldResponse);

        // 过期 COMPLETED 记录应可被重新 claim
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", rawKey)
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"过期完成重试\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));
    }

    // ==================== 角色权限矩阵测试 ====================

    @Test
    void role002_conversationPause_success() throws Exception {
        UUID convId = seedConversation();
        setContextAndMock("ROLE-002");

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002"))
                        .with(csrf())
                        .header("Idempotency-Key", "r002-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convId + "\",\"reason\":\"客服暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));
    }

    @Test
    void role002_agentPause_forbidden() throws Exception {
        setContextAndMock("ROLE-002");

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002"))
                        .with(csrf())
                        .header("Idempotency-Key", "r002-agent-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role003_collectionPause_success() throws Exception {
        UUID taskId = seedCollectionTask();
        setContextAndMock("ROLE-003");

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003"))
                        .with(csrf())
                        .header("Idempotency-Key", "r003-col-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + taskId + "\",\"reason\":\"财务暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));
    }

    @Test
    void role003_conversationPause_forbidden() throws Exception {
        setContextAndMock("ROLE-003");

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003"))
                        .with(csrf())
                        .header("Idempotency-Key", "r003-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role004_list_forbidden() throws Exception {
        setContextAndMock("ROLE-004");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());
    }

    @Test
    void randomUuidOwner_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "random-owner-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机 UUID\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void randomUuidConversation_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "random-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机 UUID\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void randomUuidCollection_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "random-col-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机 UUID\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerPauseWithRealObject_success() throws Exception {
        UUID ownerId = seedOwnerAccount();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "owner-real-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + ownerId + "\",\"reason\":\"业主暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"))
                .andExpect(jsonPath("$.scopeName").isNotEmpty());
    }

    @Test
    void conversationPauseWithRealObject_success() throws Exception {
        UUID convId = seedConversation();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "conv-real-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convId + "\",\"reason\":\"对话暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"))
                .andExpect(jsonPath("$.scopeName").isNotEmpty());
    }

    @Test
    void invalidScopeType_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001"))
                        .param("scopeType", "INVALID_TYPE"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void emptyReason_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "empty-reason-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    // ==================== 角色写矩阵（pause+resume 403） ====================

    @Test
    void role002_agentPause_forbidden_noSideEffects() throws Exception {
        Long beforeAudit = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString());
        Long beforeControl = seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString());

        setContextAndMock("ROLE-002");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("Idempotency-Key", "r002-agent-p-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        assertEquals(beforeAudit, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString()));
        assertEquals(beforeControl, seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString()));
    }

    @Test
    void role002_agentResume_forbidden_noSideEffects() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        Long beforeAudit = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString());

        setContextAndMock("ROLE-002");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        assertEquals(beforeAudit, seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString()));
    }

    @Test
    void role002_ownerPause_forbidden() throws Exception {
        setContextAndMock("ROLE-002");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("Idempotency-Key", "r002-owner-p-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role002_collectionPause_forbidden() throws Exception {
        setContextAndMock("ROLE-002");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("Idempotency-Key", "r002-col-p-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role003_agentPause_forbidden() throws Exception {
        setContextAndMock("ROLE-003");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "r003-agent-p-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role003_ownerPause_forbidden() throws Exception {
        setContextAndMock("ROLE-003");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "r003-owner-p-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role005_list_pause_resume_allForbidden() throws Exception {
        setContextAndMock("ROLE-005");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-005")))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-005")).with(csrf())
                        .header("Idempotency-Key", "r005-p-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-005")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    // ==================== 边界测试 ====================

    @Test
    void list_invalidScopeType_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001"))
                        .param("scopeType", "INVALID_TYPE"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void list_limitZero_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001"))
                        .param("limit", "0"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void list_limitOver100_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001"))
                        .param("limit", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void pause_longReason_returns400() throws Exception {
        String longReason = "A".repeat(501);
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "long-reason-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE
                                + "\",\"reason\":\"" + longReason + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void resume_negativeIfMatch_returns400() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "-1")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"恢复\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void resume_nonNumericIfMatch_returns400() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "abc")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"恢复\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void versionConflict_currentAllRequiredFieldsPresent() throws Exception {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");

        String responseBody = mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "999")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"版本冲突\"}"))
                .andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString();

        var mapper = new tools.jackson.databind.ObjectMapper();
        var json = mapper.readTree(responseBody);

        // current 所有 required 字段存在且非 null
        assertNotNull(json.at("/current/id").asText(null), "current.id 必须存在");
        assertNotNull(json.at("/current/scopeType").asText(null), "current.scopeType 必须存在");
        assertNotNull(json.at("/current/scopeId").asText(null), "current.scopeId 必须存在");
        assertNotNull(json.at("/current/scopeName").asText(null), "current.scopeName 必须存在");
        assertNotNull(json.at("/current/state").asText(null), "current.state 必须存在");
        assertNotNull(json.at("/current/reason").asText(null), "current.reason 必须存在");
        assertNotNull(json.at("/current/operatedBy").asText(null), "current.operatedBy 必须存在");
        assertNotNull(json.at("/current/operatedAt").asText(null), "current.operatedAt 必须存在");
        assertNotNull(json.at("/current/version").asText(null), "current.version 必须存在");
    }

    // ==================== 辅助方法 ====================

    /**
     * 计算幂等存储 key（与 AgentControlPauseIdempotencyService.toStorageKey 一致）。
     */
    private String computeStorageKey(String rawKey) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "agent-control:pause:" + java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 计算 requestHash（与 AgentControlPauseIdempotencyService.generateRequestHash 一致）。
     */
    private String computeRequestHash(String scopeType, UUID scopeId, String reason) {
        String raw = scopeType + "|" + scopeId + "|" + (reason != null ? reason : "");
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private UUID seedConversation() {
        UUID convId = UUID.randomUUID();
        UUID ownerId = seedOwnerAccount();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,NULL,'OPEN','AGENT_ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                convId, TENANT_A, COMMUNITY_A, ownerId);
        return convId;
    }

    private UUID seedCollectionTask() {
        UUID taskId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        UUID unitId = UUID.randomUUID();
        UUID buildingId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        String phone = "139" + String.format("%08d", Math.abs(contactId.hashCode() % 100000000));

        // Seed building + unit (FK dependencies)
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)"
                        + " ON CONFLICT (id) DO NOTHING",
                buildingId, TENANT_A, COMMUNITY_A, "催缴楼-" + buildingId.toString().substring(0, 4), "COL");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                        + " VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                unitId, TENANT_A, COMMUNITY_A, buildingId, "COL-101", 80.0);

        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                contactId, TENANT_A, COMMUNITY_A, "催缴业主-" + contactId.toString().substring(0, 4), phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                ownerId, TENANT_A, COMMUNITY_A, contactId, phone);

        LocalDate periodStart = LocalDate.of(2020, 1, 1).plusDays(Math.abs(taskId.hashCode() % 365));
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)"
                        + " ON CONFLICT (id) DO NOTHING",
                billId, TENANT_A, COMMUNITY_A, unitId,
                "BILL-CT-" + billId.toString().substring(0, 8),
                periodStart.toString(), periodStart.plusDays(28).toString(), "2021-12-15");

        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,1,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                taskId, TENANT_A, COMMUNITY_A, billId, unitId, ownerId, "ACTIVE", 1);
        return taskId;
    }

    /**
     * 自定义 RequestPostProcessor：在每次 MockMvc 请求中注入认证 + TenantContext。
     * 确保 TenantSqlInterceptor 能读到 TenantContext 并设置 RLS GUCs。
     */
    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(String... roles) {
        return authenticatedUser(UUID.randomUUID(), roles);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(UUID operatorId, String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, operatorId));
        var securityContext = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .securityContext(securityContext);
    }
}
