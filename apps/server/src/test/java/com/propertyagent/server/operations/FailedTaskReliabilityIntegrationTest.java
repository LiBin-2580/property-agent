package com.propertyagent.server.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.propertyagent.server.identity.api.CurrentActorService;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M8 可靠性集成测试：幂等、失败任务全生命周期、correlationId 审计链。
 *
 * <p>TEST-REL-001：幂等性（同 Key 重放、不同载荷冲突、RUNNING 进行中）
 * TEST-REL-002：失败任务全生命周期（状态机、原子 WorkItem/AgentRun 创建、拒绝路径无副作用）
 * TEST-REL-003：correlationId 审计链（跨操作关联、敏感字段过滤）</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class FailedTaskReliabilityIntegrationTest {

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
    @Autowired
    private MockMvc mockMvc;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OPERATOR_A = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HexFormat HEX = HexFormat.of();

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE failed_task CASCADE");
        seed.execute("TRUNCATE TABLE work_item CASCADE");
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        seed.execute("DELETE FROM idempotency_record WHERE key LIKE 'failed-task:%'");
        seed.execute("DELETE FROM agent_run WHERE registration_key LIKE 'failed-task:%'");
        setContextAndMock("ROLE-001");
    }

    // ==================== TEST-REL-001: 幂等性 ====================

    @Test
    void takeover_sameKeySamePayload_replaysFirstResult() throws Exception {
        UUID ftId = insertFailedTask("AGENT", 0);

        // 第一次请求：成功接管
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "idem-tk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));

        // 同 Key + 同载荷重放：返回相同结果
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "idem-tk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));
    }

    @Test
    void takeover_sameKeyDifferentPayload_returnsIdempotencyConflict() throws Exception {
        UUID ftId = insertFailedTask("AGENT", 0);

        // 第一次请求：成功接管（If-Match: 0）
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "idem-tk-conflict")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));

        // 同 Key + 不同载荷（If-Match: 1 → 不同 requestHash）：409 IDEMPOTENCY_CONFLICT
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "idem-tk-conflict")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"))
                .andExpect(jsonPath("$.current").isNotEmpty());
    }

    @Test
    void takeover_idempotentReplay_rechecksBusinessDomainAuthorization() throws Exception {
        UUID ftId = insertFailedTask("COLLECTION", 0);
        String key = "idem-tk-cross-domain-replay";
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", key).header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk());
        int idempotencyCount = countIdempotencyRecords();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", key).header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002")).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.current").doesNotExist());
        assertEquals(idempotencyCount, countIdempotencyRecords());
        assertEquals(1, countWorkItems(), "未授权重放不得创建第二个 WorkItem");
    }

    @Test
    void takeover_runningInProgress_returnsTaskInProgress() throws Exception {
        UUID ftId = insertFailedTask("AGENT", 0);
        String idempotencyKey = "idem-tk-running";

        // 预插入 RUNNING 幂等记录，模拟并发处理中
        String storageKey = computeTakeoverStorageKey(idempotencyKey);
        String requestHash = computeRequestHash(ftId, "0");
        seed.update(
                "INSERT INTO idempotency_record(tenant_id, key, request_hash, response, status, created_at, expires_at)"
                        + " VALUES(?, ?, ?, NULL, 'RUNNING', NOW(), NOW() + INTERVAL '24 hours')",
                TENANT_A, storageKey, requestHash);

        // 请求应返回409 TASK_IN_PROGRESS
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", idempotencyKey)
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TASK_IN_PROGRESS"));
    }

    @Test
    void retry_sameKeySamePayload_replaysFirstResult() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId, true);
        insertAgentRun(sourceId, "AGENT", "FAILED");

        // 第一次请求：成功重试
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "idem-rk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"));

        // 同 Key + 同载荷重放：返回相同结果
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "idem-rk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"));
    }

    @Test
    void retry_sameKeyDifferentPayload_returnsIdempotencyConflict() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId, true);
        insertAgentRun(sourceId, "AGENT", "FAILED");

        // 第一次请求：成功重试（If-Match: 0）
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "idem-rk-conflict")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"));

        // 同 Key + 不同载荷（If-Match: 1）：409 IDEMPOTENCY_CONFLICT
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "idem-rk-conflict")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"))
                .andExpect(jsonPath("$.current").isNotEmpty());
    }

    @Test
    void retry_idempotencyConflict_rechecksBusinessDomainAuthorization() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("COLLECTION", 0, sourceId, true);
        insertAgentRun(sourceId, "COLLECTION", "FAILED");
        String key = "idem-rk-cross-domain-conflict";
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", key).header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted());
        int idempotencyCount = countIdempotencyRecords();
        int agentRunCount = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", key).header("If-Match", "1")
                        .with(authenticatedUser("ROLE-002")).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.current").doesNotExist());
        assertEquals(idempotencyCount, countIdempotencyRecords());
        assertEquals(agentRunCount, countAgentRuns(), "未授权冲突不得创建重试 AgentRun");
    }

    // ==================== TEST-REL-002: 失败任务全生命周期 ====================

    @Test
    void takeover_failedToTakenOver_success() throws Exception {
        UUID ftId = insertFailedTask("AGENT", 0);
        int workItemsBefore = countWorkItems();
        int failedTaskCount = countFailedTasks();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "lifecycle-tk-success")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.takeoverBy").isNotEmpty())
                .andExpect(jsonPath("$.takeoverWorkItemId").isNotEmpty());

        // 原子性：WorkItem +1，failed_task 数量不变（只更新状态）
        assertEquals(workItemsBefore + 1, countWorkItems(), "接管必须原子创建 WorkItem");
        assertEquals(failedTaskCount, countFailedTasks(), "接管不得新增 failed_task 行");

        // 验证 failed_task 状态已更新
        String status = seed.queryForObject(
                "SELECT status FROM failed_task WHERE id=?::uuid", String.class, ftId);
        assertEquals("TAKEN_OVER", status, "状态必须变为 TAKEN_OVER");

        Long version = seed.queryForObject(
                "SELECT version FROM failed_task WHERE id=?::uuid", Long.class, ftId);
        assertEquals(1L, version, "版本必须递增到 1");
    }

    @Test
    void takeover_idempotentReplay_doesNotCreateSecondWorkItem() throws Exception {
        UUID ftId = insertFailedTask("AGENT", 0);
        String idempotencyKey = "lifecycle-tk-idem";

        // 第一次接管
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", idempotencyKey)
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));

        int workItemsAfterFirst = countWorkItems();

        // 幂等重放
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", idempotencyKey)
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));

        assertEquals(workItemsAfterFirst, countWorkItems(),
                "幂等重放不得创建第二个 WorkItem");
    }

    @Test
    void retry_failedToRetrySubmitted_success() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId, true);
        insertAgentRun(sourceId, "AGENT", "FAILED");
        int agentRunsBefore = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "lifecycle-rk-success")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"))
                .andExpect(jsonPath("$.failedTask.version").value(1))
                .andExpect(jsonPath("$.task").isNotEmpty())
                .andExpect(jsonPath("$.task.id").isNotEmpty())
                .andExpect(jsonPath("$.task.status").value("PENDING"));

        // 创建了新的 AgentRun（重试源任务）
        assertEquals(agentRunsBefore + 1, countAgentRuns(), "重试必须创建新 AgentRun");

        // failed_task 状态已更新
        String ftStatus = seed.queryForObject(
                "SELECT status FROM failed_task WHERE id=?::uuid", String.class, ftId);
        assertEquals("RETRY_SUBMITTED", ftStatus, "状态必须变为 RETRY_SUBMITTED");

        // retry_task_id 已设置
        Object retryTaskId = seed.queryForObject(
                "SELECT retry_task_id FROM failed_task WHERE id=?::uuid", Object.class, ftId);
        assertNotNull(retryTaskId, "retry_task_id 必须设置");
    }

    @Test
    void retry_takenOverToRetrySubmitted_success() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertTakenOverTask("AGENT", sourceId);
        insertAgentRun(sourceId, "AGENT", "FAILED");
        int agentRunsBefore = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "lifecycle-rk-takenover")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"))
                .andExpect(jsonPath("$.failedTask.version").value(2));

        assertEquals(agentRunsBefore + 1, countAgentRuns(),
                "TAKEN_OVER → RETRY_SUBMITTED 必须创建新 AgentRun");

        String ftStatus = seed.queryForObject(
                "SELECT status FROM failed_task WHERE id=?::uuid", String.class, ftId);
        assertEquals("RETRY_SUBMITTED", ftStatus, "状态必须变为 RETRY_SUBMITTED");
    }

    @Test
    void retry_idempotentReplay_doesNotCreateSecondSourceTask() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId, true);
        insertAgentRun(sourceId, "AGENT", "FAILED");
        String idempotencyKey = "lifecycle-rk-idem";

        // 第一次重试
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", idempotencyKey)
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"));

        int agentRunsAfterFirst = countAgentRuns();

        // 幂等重放
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", idempotencyKey)
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"));

        assertEquals(agentRunsAfterFirst, countAgentRuns(),
                "幂等重放不得创建第二个来源 AgentRun");
    }

    @Test
    void retry_nonRetryable_returns400() throws Exception {
        UUID ftId = insertFailedTaskWithRetryable("AGENT", 0, false);
        int agentRunsBefore = countAgentRuns();
        int workItemsBefore = countWorkItems();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "lifecycle-rk-nonretryable")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 不可重试 → 不得创建任何资源
        assertEquals(agentRunsBefore, countAgentRuns(), "不可重试拒绝不得创建 AgentRun");
        assertEquals(workItemsBefore, countWorkItems(), "不可重试拒绝不得创建 WorkItem");
    }

    @Test
    void retry_attemptsExceeded_returns400() throws Exception {
        // attempts == maxAttempts → 不可重试
        UUID ftId = insertFailedTaskWithAttempts("AGENT", 10, 10, true);
        int agentRunsBefore = countAgentRuns();
        int workItemsBefore = countWorkItems();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "lifecycle-rk-exceeded")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertEquals(agentRunsBefore, countAgentRuns(), "次数耗尽拒绝不得创建 AgentRun");
        assertEquals(workItemsBefore, countWorkItems(), "次数耗尽拒绝不得创建 WorkItem");
    }

    @Test
    void retry_versionConflict_returns409() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId, true);
        insertAgentRun(sourceId, "AGENT", "FAILED");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "lifecycle-rk-verconflict")
                        .header("If-Match", "999")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.current").isNotEmpty());
    }

    @Test
    void retry_allRejectPaths_noSourceTaskNoWorkItemNoIdempotencyResidue() throws Exception {
        // 不可重试场景：验证所有拒绝路径均无副作用
        UUID ftId = insertFailedTaskWithRetryable("AGENT", 0, false);

        int workItemsBefore = countWorkItems();
        int failedTaskCountBefore = countFailedTasks();
        int auditBefore = countAuditEvents();
        int idemBefore = countIdempotencyRecords();
        int runningIdemBefore = countRunningIdempotencyRecords();
        int agentRunsBefore = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "lifecycle-rk-no-residue")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isBadRequest());

        assertEquals(workItemsBefore, countWorkItems(), "拒绝路径不得创建 WorkItem");
        assertEquals(failedTaskCountBefore, countFailedTasks(), "拒绝路径不得修改 failed_task 数量");
        assertFailedTaskVersionUnchanged(ftId, 0L, "拒绝路径不得改变版本");
        assertEquals(auditBefore, countAuditEvents(), "拒绝路径不得产生审计事件");
        assertEquals(idemBefore, countIdempotencyRecords(), "拒绝路径不得遗留幂等记录");
        assertEquals(runningIdemBefore, countRunningIdempotencyRecords(), "拒绝路径不得遗留 RUNNING 幂等记录");
        assertEquals(agentRunsBefore, countAgentRuns(), "拒绝路径不得创建来源 AgentRun");
    }

    // ==================== TEST-REL-003: correlationId 审计链 ====================

    @Test
    void fullChain_failedToTakeoverToRetry_auditEventsCorrelated() throws Exception {
        String correlationId = "test-corr-" + UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithCorrelation("AGENT", 0, sourceId, true, correlationId);
        insertAgentRun(sourceId, "AGENT", "FAILED");

        // ===== Step 1: Takeover（FAILED → TAKEN_OVER）=====
        MockHttpServletResponse takeoverResp = mockMvc.perform(
                        post("/api/v1/failed-tasks/" + ftId + "/takeover")
                                .header("Idempotency-Key", "audit-chain-tk")
                                .header("If-Match", "0")
                                .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"))
                .andReturn().getResponse();

        JsonNode takeoverBody = MAPPER.readTree(takeoverResp.getContentAsString());
        assertNotNull(takeoverBody.get("takeoverWorkItemId"), "接管响应必须包含 takeoverWorkItemId");

        // 验证 FAILED_TASK_TAKEN_OVER 审计事件
        MockHttpServletResponse auditTkResp = mockMvc.perform(
                        get("/api/v1/audit-events")
                                .param("action", "FAILED_TASK_TAKEN_OVER")
                                .param("objectId", ftId.toString())
                                .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andReturn().getResponse();

        JsonNode auditTkJson = MAPPER.readTree(auditTkResp.getContentAsString());
        assertTrue(auditTkJson.get("total").asInt() >= 1, "必须存在 FAILED_TASK_TAKEN_OVER 审计事件");

        JsonNode tkEvent = auditTkJson.get("items").get(0);
        assertEquals(correlationId, tkEvent.get("correlationId").asText(),
                "takeover 审计事件 correlationId 必须与 failed_task 一致");
        assertEquals("AGENT", tkEvent.get("businessDomain").asText(),
                "takeover 审计事件 businessDomain 必须一致");
        assertEquals("failed_task", tkEvent.get("objectType").asText(),
                "takeover 审计事件 objectType 必须为 failed_task");
        assertEquals(ftId.toString(), tkEvent.get("objectId").asText(),
                "takeover 审计事件 objectId 必须为 failedTaskId");
        assertEquals(OPERATOR_A.toString(), tkEvent.get("actorId").asText(),
                "takeover 审计事件 actorId 必须为操作人");
        assertEquals("SUCCESS", tkEvent.get("result").asText(),
                "takeover 审计事件 result 必须为 SUCCESS");
        assertEquals("FAILED", tkEvent.get("fromState").asText(),
                "takeover 审计事件 fromState 必须为 FAILED");
        assertEquals("TAKEN_OVER", tkEvent.get("toState").asText(),
                "takeover 审计事件 toState 必须为 TAKEN_OVER");

        // 验证 context 不包含敏感字段
        JsonNode tkContext = tkEvent.get("context");
        if (tkContext != null && !tkContext.isNull()) {
            assertNoSensitiveKeys(tkContext, "takeover 审计 context");
        }

        // ===== Step 2: Retry（TAKEN_OVER → RETRY_SUBMITTED）=====
        MockHttpServletResponse retryResp = mockMvc.perform(
                        post("/api/v1/failed-tasks/" + ftId + "/retry")
                                .header("Idempotency-Key", "audit-chain-rk")
                                .header("If-Match", "1")
                                .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"))
                .andReturn().getResponse();

        // 验证 FAILED_TASK_RETRY_SUBMITTED 审计事件
        MockHttpServletResponse auditRkResp = mockMvc.perform(
                        get("/api/v1/audit-events")
                                .param("action", "FAILED_TASK_RETRY_SUBMITTED")
                                .param("objectId", ftId.toString())
                                .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andReturn().getResponse();

        JsonNode auditRkJson = MAPPER.readTree(auditRkResp.getContentAsString());
        assertTrue(auditRkJson.get("total").asInt() >= 1, "必须存在 FAILED_TASK_RETRY_SUBMITTED 审计事件");

        JsonNode rkEvent = auditRkJson.get("items").get(0);
        assertEquals(correlationId, rkEvent.get("correlationId").asText(),
                "retry 审计事件 correlationId 必须与 failed_task 一致");
        assertEquals("AGENT", rkEvent.get("businessDomain").asText(),
                "retry 审计事件 businessDomain 必须一致");
        assertEquals("failed_task", rkEvent.get("objectType").asText(),
                "retry 审计事件 objectType 必须为 failed_task");
        assertEquals(ftId.toString(), rkEvent.get("objectId").asText(),
                "retry 审计事件 objectId 必须为 failedTaskId");
        assertEquals(OPERATOR_A.toString(), rkEvent.get("actorId").asText(),
                "retry 审计事件 actorId 必须为操作人");
        assertEquals("SUCCESS", rkEvent.get("result").asText(),
                "retry 审计事件 result 必须为 SUCCESS");
        assertEquals("TAKEN_OVER", rkEvent.get("fromState").asText(),
                "retry 审计事件 fromState 必须为 TAKEN_OVER");
        assertEquals("RETRY_SUBMITTED", rkEvent.get("toState").asText(),
                "retry 审计事件 toState 必须为 RETRY_SUBMITTED");

        // 验证 context 不包含敏感字段
        JsonNode rkContext = rkEvent.get("context");
        if (rkContext != null && !rkContext.isNull()) {
            assertNoSensitiveKeys(rkContext, "retry 审计 context");
        }

        // ===== Step 3: 验证两次审计事件共享同一 correlationId =====
        assertEquals(
                tkEvent.get("correlationId").asText(),
                rkEvent.get("correlationId").asText(),
                "takeover 和 retry 的审计事件必须共享同一 correlationId");
    }

    // ==================== Helpers ====================

    /**
     * 断言 JSON 节点中不包含敏感键（token/password/secret/Authorization 等）。
     */
    private void assertNoSensitiveKeys(JsonNode node, String context) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isObject()) {
            var fieldNames = node.fieldNames();
            while (fieldNames.hasNext()) {
                String originalName = fieldNames.next();
                String normalized = originalName.toLowerCase(Locale.ROOT);
                assertFalse(
                        normalized.equals("token") || normalized.equals("password")
                                || normalized.equals("secret") || normalized.equals("authorization")
                                || normalized.equals("credential") || normalized.equals("nonce")
                                || normalized.equals("signature"),
                        context + " 不得包含敏感键: " + originalName);
                assertNoSensitiveKeys(node.get(originalName), context + "." + originalName);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoSensitiveKeys(node.get(i), context + "[" + i + "]");
            }
        }
    }

    private UUID insertFailedTask(String domain, long version) {
        return insertFailedTaskWithSource(domain, version, UUID.randomUUID(), true);
    }

    private UUID insertFailedTaskWithRetryable(String domain, long version, boolean retryable) {
        return insertFailedTaskWithSource(domain, version, UUID.randomUUID(), retryable);
    }

    private UUID insertFailedTaskWithSource(String domain, long version, UUID sourceId, boolean retryable) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,"
                        + "business_domain,status,attempts,max_attempts,retryable,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, sourceId, "AGENT_RUN", "agent_run",
                domain, "FAILED", 1, 10, retryable, version);
        return id;
    }

    private UUID insertFailedTaskWithAttempts(String domain, int attempts, int maxAttempts, boolean retryable) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,"
                        + "business_domain,status,attempts,max_attempts,retryable,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, UUID.randomUUID(), "AGENT_RUN", "agent_run",
                domain, "FAILED", attempts, maxAttempts, retryable, 0L);
        return id;
    }

    private UUID insertFailedTaskWithCorrelation(String domain, long version, UUID sourceId,
                                                  boolean retryable, String correlationId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,"
                        + "business_domain,status,attempts,max_attempts,retryable,correlation_id,"
                        + "version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, sourceId, "AGENT_RUN", "agent_run",
                domain, "FAILED", 1, 10, retryable, correlationId, version);
        return id;
    }

    private UUID insertTakenOverTask(String domain, UUID sourceId) {
        UUID id = UUID.randomUUID();
        UUID workItemId = UUID.randomUUID();
        seed.update("INSERT INTO failed_task"
                        + "(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,"
                        + "status,attempts,max_attempts,retryable,"
                        + "takeover_by,takeover_at,takeover_work_item_id,"
                        + "version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, sourceId, "AGENT_RUN", "agent_run", domain,
                "TAKEN_OVER", 1, 10, true,
                OPERATOR_A, workItemId,
                1L);
        return id;
    }

    private void insertAgentRun(UUID agentRunId, String agentType, String status) {
        seed.update("INSERT INTO agent_run"
                        + "(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                        + "payload_version,payload,registration_key,version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?::jsonb,?,0,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, agentRunId, agentType, status,
                "agent-run-v1", "{}", "test-src-" + agentRunId);
    }

    private int countWorkItems() {
        Integer count = seed.queryForObject("SELECT count(*) FROM work_item", Integer.class);
        return count != null ? count : 0;
    }

    private int countFailedTasks() {
        Integer count = seed.queryForObject("SELECT count(*) FROM failed_task", Integer.class);
        return count != null ? count : 0;
    }

    private int countAuditEvents() {
        Integer count = seed.queryForObject("SELECT count(*) FROM audit_event", Integer.class);
        return count != null ? count : 0;
    }

    private int countIdempotencyRecords() {
        Integer count = seed.queryForObject("SELECT count(*) FROM idempotency_record", Integer.class);
        return count != null ? count : 0;
    }

    private int countRunningIdempotencyRecords() {
        Integer count = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE status='RUNNING'", Integer.class);
        return count != null ? count : 0;
    }

    private int countAgentRuns() {
        Integer count = seed.queryForObject("SELECT count(*) FROM agent_run", Integer.class);
        return count != null ? count : 0;
    }

    private void assertFailedTaskVersionUnchanged(UUID ftId, long expectedVersion, String context) {
        Long version = seed.queryForObject(
                "SELECT version FROM failed_task WHERE id=?::uuid", Long.class, ftId);
        assertEquals(expectedVersion, version, context + ": version 不得改变");
    }

    /**
     * 计算 takeover 幂等存储键：namespace + SHA-256(rawKey)。
     */
    private static String computeTakeoverStorageKey(String rawKey) {
        return "failed-task:takeover:" + sha256Hex(rawKey);
    }

    /**
     * 计算请求载荷哈希：SHA-256(failedTaskId + "|" + ifMatch)。
     */
    private static String computeRequestHash(UUID failedTaskId, String ifMatch) {
        return sha256Hex(failedTaskId + "|" + (ifMatch != null ? ifMatch : ""));
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private void setContextAndMock(String... roles) {
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(OPERATOR_A, "测试管理员", List.of(roles))));
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles)
                        .map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_A));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles)
                        .map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_A));
        var sc = SecurityContextHolder.createEmptyContext();
        sc.setAuthentication(auth);
        return securityContext(sc);
    }
}
