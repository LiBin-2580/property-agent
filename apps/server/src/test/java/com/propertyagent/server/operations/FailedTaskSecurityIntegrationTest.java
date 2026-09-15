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

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M8-7a：FailedTask 安全矩阵集成测试。
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class FailedTaskSecurityIntegrationTest {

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
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID OPERATOR_A = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final ObjectMapper MAPPER = new ObjectMapper();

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
        // Create Tenant B for cross-tenant tests
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,?,'ACTIVE') ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B", "ACTIVE");
        setContextAndMock("ROLE-001");
    }

    // ==================== TEST-SEC-006: 跨 Tenant ProblemDetails 精确字段比较 ====================

    @Test
    void crossTenant_takeover_matchesRandomUuidProblemDetails() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);

        MockHttpServletResponse crossTenant = mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "cross-tenant-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)).with(csrf()))
                .andReturn().getResponse();

        MockHttpServletResponse randomUuid = mockMvc.perform(post("/api/v1/failed-tasks/" + UUID.randomUUID() + "/takeover")
                        .header("Idempotency-Key", "random-uuid-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andReturn().getResponse();

        assertSameNotFoundProblem(crossTenant, randomUuid, "takeover 跨 Tenant vs 随机 UUID");
    }

    @Test
    void crossTenant_retry_matchesRandomUuidProblemDetails() throws Exception {
        UUID ftId = insertFailedTaskWithRetryable(TENANT_A, COMMUNITY_A, "AGENT", 0, true);

        MockHttpServletResponse crossTenant = mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "cross-tenant-retry-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)).with(csrf()))
                .andReturn().getResponse();

        MockHttpServletResponse randomUuid = mockMvc.perform(post("/api/v1/failed-tasks/" + UUID.randomUUID() + "/retry")
                        .header("Idempotency-Key", "random-uuid-retry-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andReturn().getResponse();

        assertSameNotFoundProblem(crossTenant, randomUuid, "retry 跨 Tenant vs 随机 UUID");
    }

    @Test
    void crossTenant_auditDetail_matchesRandomUuidProblemDetails() throws Exception {
        UUID eventId = insertAuditEvent(TENANT_A, "AGENT");

        MockHttpServletResponse crossTenant = mockMvc.perform(
                        get("/api/v1/audit-events/" + eventId)
                                .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)))
                .andReturn().getResponse();

        MockHttpServletResponse randomUuid = mockMvc.perform(
                        get("/api/v1/audit-events/" + UUID.randomUUID())
                                .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)))
                .andReturn().getResponse();

        assertSameNotFoundProblem(crossTenant, randomUuid, "audit-event 跨 Tenant vs 随机 UUID");
    }

    // ==================== 跨 Tenant 写请求无副作用 ====================

    @Test
    void crossTenant_takeover_noSideEffects() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);
        int workItemsBefore = countWorkItems();
        int failedTaskCountBefore = countFailedTasks();
        int auditBefore = countAuditEvents();
        int idemBefore = countIdempotencyRecords();
        int runningIdemBefore = countRunningIdempotencyRecords();
        int sourceRunsBefore = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "cross-tenant-tk-noeffect")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)).with(csrf()))
                .andExpect(status().isNotFound());

        assertEquals(workItemsBefore, countWorkItems(), "跨 Tenant takeover 不得创建 WorkItem");
        assertEquals(failedTaskCountBefore, countFailedTasks(), "跨 Tenant takeover 不得修改 failed_task 数量");
        assertFailedTaskVersionUnchanged(ftId, 0L, "跨 Tenant takeover 不得改变原 FailedTask");
        assertEquals(auditBefore, countAuditEvents(), "跨 Tenant takeover 不得产生审计");
        assertEquals(idemBefore, countIdempotencyRecords(), "跨 Tenant takeover 不得产生幂等记录");
        assertEquals(runningIdemBefore, countRunningIdempotencyRecords(), "跨 Tenant takeover 不得遗留 RUNNING 幂等");
        assertEquals(sourceRunsBefore, countAgentRuns(), "跨 Tenant takeover 不得创建来源 AgentRun");
    }

    @Test
    void crossTenant_retry_noSideEffects() throws Exception {
        UUID ftId = insertFailedTaskWithRetryable(TENANT_A, COMMUNITY_A, "AGENT", 0, true);
        int workItemsBefore = countWorkItems();
        int failedTaskCountBefore = countFailedTasks();
        int auditBefore = countAuditEvents();
        int idemBefore = countIdempotencyRecords();
        int runningIdemBefore = countRunningIdempotencyRecords();
        int sourceRunsBefore = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "cross-tenant-rk-noeffect")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)).with(csrf()))
                .andExpect(status().isNotFound());

        assertEquals(workItemsBefore, countWorkItems(), "跨 Tenant retry 不得创建 WorkItem");
        assertEquals(failedTaskCountBefore, countFailedTasks(), "跨 Tenant retry 不得修改 failed_task 数量");
        assertFailedTaskVersionUnchanged(ftId, 0L, "跨 Tenant retry 不得改变原 FailedTask");
        assertEquals(auditBefore, countAuditEvents(), "跨 Tenant retry 不得产生审计");
        assertEquals(idemBefore, countIdempotencyRecords(), "跨 Tenant retry 不得产生幂等记录");
        assertEquals(runningIdemBefore, countRunningIdempotencyRecords(), "跨 Tenant retry 不得遗留 RUNNING 幂等");
        assertEquals(sourceRunsBefore, countAgentRuns(), "跨 Tenant retry 不得创建来源 AgentRun");
    }

    // ==================== TEST-AGT-001: 角色域越权 + 403 无副作用 ====================

    @Test
    void roleDomain_takeover_role002_agentDomain_returns403_noSideEffects() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);
        int workItemsBefore = countWorkItems();
        int auditBefore = countAuditEvents();
        int idemBefore = countIdempotencyRecords();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "forbidden-key-002")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());

        assertEquals(workItemsBefore, countWorkItems(), "403 不得创建 WorkItem");
        assertEquals(auditBefore, countAuditEvents(), "403 不得产生越权成功审计");
        assertEquals(idemBefore, countIdempotencyRecords(), "403 不得产生幂等记录");
    }

    @Test
    void roleDomain_takeover_role003_agentDomain_returns403_noSideEffects() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);
        int workItemsBefore = countWorkItems();
        int auditBefore = countAuditEvents();
        int idemBefore = countIdempotencyRecords();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "forbidden-key-003")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-003", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());

        assertEquals(workItemsBefore, countWorkItems(), "403 不得创建 WorkItem");
        assertEquals(auditBefore, countAuditEvents(), "403 不得产生越权成功审计");
        assertEquals(idemBefore, countIdempotencyRecords(), "403 不得产生幂等记录");
    }

    @Test
    void roleDomain_auditRole002_agentDomain_returnsEmpty() throws Exception {
        insertAuditEvent(TENANT_A, "AGENT");

        JsonNode json = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/audit-events")
                                .param("businessDomain", "AGENT")
                                .with(authenticatedUser("ROLE-002", TENANT_A, COMMUNITY_A)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(0, json.get("total").asInt());
    }

    // ==================== TEST-REL-001: 拒绝路径重试仍为稳定 403 ====================

    @Test
    void role002_takeover_retrySameKey_stable403() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);

        // 第一次 403
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "stable-forbidden-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());

        // 同 Key 重试仍为 403，不得变成 TASK_IN_PROGRESS
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "stable-forbidden-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    // ==================== TEST-REL-002: 拒绝路径无副作用 ====================

    @Test
    void takeover_stateConflict_noWorkItemCreated() throws Exception {
        UUID ftId = insertTakenOverTask(TENANT_A, COMMUNITY_A, "AGENT");

        int workItemCountBefore = countWorkItems();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "no-side-effect-key")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isConflict());

        assertEquals(workItemCountBefore, countWorkItems(),
                "STATE_CONFLICT 拒绝路径不得创建 WorkItem");
    }

    @Test
    void takeover_versionConflict_noWorkItemCreated() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 5);

        int workItemCountBefore = countWorkItems();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "version-conflict-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isConflict());

        assertEquals(workItemCountBefore, countWorkItems(),
                "VERSION_CONFLICT 拒绝路径不得创建 WorkItem");
    }

    @Test
    void takeover_forbidden_noWorkItemCreated() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);

        int workItemCountBefore = countWorkItems();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "forbidden-no-side-effect")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());

        assertEquals(workItemCountBefore, countWorkItems(),
                "403 拒绝路径不得创建 WorkItem");
    }

    // ==================== TEST-SM-010: 状态机非法转换 ====================

    @Test
    void stateMachine_takenOverCannotBeTakenOverAgain() throws Exception {
        UUID ftId = insertTakenOverTask(TENANT_A, COMMUNITY_A, "AGENT");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "double-takeover")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void stateMachine_recoveredCannotBeTakenOver() throws Exception {
        UUID ftId = insertRecoveredTask(TENANT_A, COMMUNITY_A, "AGENT");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "recovered-takeover")
                        .header("If-Match", "2")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void stateMachine_recoveredCannotBeRetried() throws Exception {
        UUID ftId = insertRecoveredTask(TENANT_A, COMMUNITY_A, "AGENT");
        int auditBefore = countAuditEvents();
        int idemBefore = countIdempotencyRecords();
        int sourceRunsBefore = countAgentRuns();

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "recovered-retry")
                        .header("If-Match", "2")
                        .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isConflict());

        assertEquals(auditBefore, countAuditEvents(), "RECOVERED→retry 拒绝不得产生成功审计");
        assertEquals(idemBefore, countIdempotencyRecords(), "RECOVERED→retry 拒绝不得产生幂等记录");
        assertEquals(sourceRunsBefore, countAgentRuns(), "RECOVERED→retry 拒绝不得创建来源任务");
    }

    // ==================== A→B→A 三段上下文隔离 ====================

    private static final UUID TENANT_C = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID COMMUNITY_C = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Test
    void threeSegmentContextIsolation_eachTenantSeesOnlyOwnData() throws Exception {
        // 三段使用不同 Tenant/Community/operatorId
        insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);
        insertFailedTask(TENANT_B, COMMUNITY_B, "CUSTOMER_SERVICE", 0);
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,'Tenant C','ACTIVE') ON CONFLICT DO NOTHING", TENANT_C);
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_C, TENANT_C, "Community C", "ACTIVE");
        insertFailedTask(TENANT_C, COMMUNITY_C, "BILLING", 0);

        // Segment A
        JsonNode jsonA = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonA.get("total").asInt(), "Segment A: Tenant A 应只看到 1 条");

        // Segment B
        JsonNode jsonB = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonB.get("total").asInt(), "Segment B: Tenant B 应只看到 1 条");

        // Segment C (第三个不同 Tenant)
        JsonNode jsonC = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_C, COMMUNITY_C)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonC.get("total").asInt(), "Segment C: Tenant C 应只看到 1 条");

        // 回到 A，仍为 1
        JsonNode jsonA2 = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonA2.get("total").asInt(), "回 A: Tenant A 应仍看到 1 条");

        // 清理并断言 ThreadLocal 无残留
        SecurityContextHolder.clearContext();
        assertNull(TenantContext.current(), "SecurityContext 清理后 TenantContext 不得残留");
    }

    // ==================== Helpers ====================

    /**
     * 断言两个 404 响应的 ProblemDetails 稳定字段完全一致（忽略 instance 路径）。
     */
    private void assertSameNotFoundProblem(MockHttpServletResponse a, MockHttpServletResponse b, String context)
            throws Exception {
        assertEquals(404, a.getStatus(), context + ": A 必须 404");
        assertEquals(404, b.getStatus(), context + ": B 必须 404");

        JsonNode jsonA = MAPPER.readTree(a.getContentAsString());
        JsonNode jsonB = MAPPER.readTree(b.getContentAsString());

        assertEquals(jsonA.get("type").asText(), jsonB.get("type").asText(), context + ": type 必须一致");
        assertEquals(jsonA.get("title").asText(), jsonB.get("title").asText(), context + ": title 必须一致");
        assertEquals(jsonA.get("status").asInt(), jsonB.get("status").asInt(), context + ": status 必须一致");
        assertEquals(jsonA.get("code").asText(), jsonB.get("code").asText(), context + ": code 必须一致");
        assertEquals(jsonA.get("detail").asText(), jsonB.get("detail").asText(), context + ": detail 必须一致");
        // instance 含请求路径，忽略
    }

    private UUID insertFailedTask(UUID tenant, UUID community, String domain, long version) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,retryable,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, tenant, community, UUID.randomUUID(), "AGENT_RUN", "agent_run", domain, "FAILED", 1, 10, true, version);
        return id;
    }

    private UUID insertFailedTaskWithRetryable(UUID tenant, UUID community, String domain, long version, boolean retryable) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,retryable,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, tenant, community, UUID.randomUUID(), "AGENT_RUN", "agent_run", domain, "FAILED", 1, 10, retryable, version);
        return id;
    }

    private UUID insertTakenOverTask(UUID tenant, UUID community, String domain) {
        UUID id = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID workItemId = UUID.randomUUID();
        seed.update("INSERT INTO failed_task"
                        + "(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,"
                        + "status,attempts,max_attempts,retryable,"
                        + "takeover_by,takeover_at,takeover_work_item_id,"
                        + "version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),?,?,NOW(),NOW())",
                id, tenant, community, sourceId, "AGENT_RUN", "agent_run", domain,
                "TAKEN_OVER", 1, 10, true,
                OPERATOR_A, workItemId,
                1L);
        return id;
    }

    private UUID insertRecoveredTask(UUID tenant, UUID community, String domain) {
        UUID id = UUID.randomUUID();
        UUID retryTaskId = UUID.randomUUID();
        seed.update("INSERT INTO failed_task"
                        + "(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,"
                        + "status,attempts,max_attempts,retryable,retry_task_id,"
                        + "version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, tenant, community, UUID.randomUUID(), "AGENT_RUN", "agent_run", domain,
                "RECOVERED", 1, 10, false, retryTaskId, 2L);
        return id;
    }

    private UUID insertAuditEvent(UUID tenant, String domain) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,actor_type,actor_id,action,object_type,object_id,result,event_hash,created_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW())",
                id, tenant, COMMUNITY_A, domain, "STAFF", OPERATOR_A, "TEST_ACTION", "test_object", UUID.randomUUID(), "SUCCESS",
                String.format("%064x", new java.math.BigInteger(id.toString().replace("-", ""), 16)));
        return id;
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

    private void setContextAndMock(String... roles) {
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(OPERATOR_A, "测试管理员", List.of(roles))));
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_A));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(
            String role, UUID tenant, UUID community) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                List.of((org.springframework.security.core.GrantedAuthority) () -> role));
        auth.setDetails(new TenantContext(tenant, community, OPERATOR_A));
        var sc = SecurityContextHolder.createEmptyContext();
        sc.setAuthentication(auth);
        return securityContext(sc);
    }
}
