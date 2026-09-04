package com.propertyagent.server.operations;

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

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class FailedTaskControllerIntegrationTest {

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
    private static final UUID OPERATOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");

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
        // Tenant B
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,?,'ACTIVE') ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B", "ACTIVE");
        setContextAndMock("ROLE-001");
    }

    // ==================== 列表查询 ====================

    @Test
    void list_empty_returnsZeroTotal() throws Exception {
        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    void list_withData_returnsPaginatedResults() throws Exception {
        insertFailedTask("AGENT", "AGENT_RUN");
        insertFailedTask("BILLING", "AGENT_RUN");

        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void list_withRetryableFilter_returnsFiltered() throws Exception {
        insertFailedTaskRetryable("AGENT", true);
        insertFailedTaskRetryable("BILLING", false);

        mockMvc.perform(get("/api/v1/failed-tasks").param("retryable", "true")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 角色域裁剪 ====================

    @Test
    void list_role001_seesAllDomains() throws Exception {
        insertFailedTask("AGENT", "AGENT_RUN");
        insertFailedTask("CUSTOMER_SERVICE", "AGENT_RUN");
        insertFailedTask("BILLING", "AGENT_RUN");
        insertFailedTask("COLLECTION", "AGENT_RUN");

        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4));
    }

    @Test
    void list_role002_seesOnlyCustomerService() throws Exception {
        insertFailedTask("AGENT", "AGENT_RUN");
        insertFailedTask("CUSTOMER_SERVICE", "AGENT_RUN");
        insertFailedTask("BILLING", "AGENT_RUN");

        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].businessDomain").value("CUSTOMER_SERVICE"));
    }

    @Test
    void list_role003_seesBillingAndCollection() throws Exception {
        insertFailedTask("AGENT", "AGENT_RUN");
        insertFailedTask("CUSTOMER_SERVICE", "AGENT_RUN");
        insertFailedTask("BILLING", "AGENT_RUN");
        insertFailedTask("COLLECTION", "AGENT_RUN");

        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void list_role002and003_unionDomains() throws Exception {
        insertFailedTask("AGENT", "AGENT_RUN");
        insertFailedTask("CUSTOMER_SERVICE", "AGENT_RUN");
        insertFailedTask("BILLING", "AGENT_RUN");
        insertFailedTask("COLLECTION", "AGENT_RUN");

        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-002", "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
    }

    @Test
    void list_role004_forbidden() throws Exception {
        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());
    }

    // ==================== 安全隔离 ====================

    @Test
    void list_tenantIsolation_tenantASeesOnlyOwnData() throws Exception {
        insertFailedTask("AGENT", "AGENT_RUN");
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                UUID.randomUUID(), TENANT_B, COMMUNITY_B, UUID.randomUUID(),
                "AGENT_RUN", "agent_run", "AGENT", "FAILED", 0, 10, 0L);

        mockMvc.perform(get("/api/v1/failed-tasks").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 接管状态机 ====================

    @Test
    void takeover_failedTask_succeeds() throws Exception {
        UUID ftId = insertFailedTaskWithVersion("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-1")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.takeoverBy").isNotEmpty());
    }

    @Test
    void takeover_nonFailedTask_returns409StateConflict() throws Exception {
        UUID ftId = insertTakenOverTask("AGENT");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-2")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"))
                .andExpect(jsonPath("$.current").isNotEmpty());
    }

    @Test
    void takeover_wrongVersion_returns409VersionConflict() throws Exception {
        UUID ftId = insertFailedTaskWithVersion("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-3")
                        .header("If-Match", "999")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.current").isNotEmpty());
    }

    @Test
    void takeover_sameIdempotencyKey_replays() throws Exception {
        UUID ftId = insertFailedTaskWithVersion("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));

        // 同 key 同载荷重放（If-Match 必须一致）
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void takeover_role002_customerServiceDomain_succeeds() throws Exception {
        UUID ftId = insertFailedTaskWithVersionDomain("CUSTOMER_SERVICE", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-cs")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_OVER"));
    }

    @Test
    void takeover_role002_agentDomain_returns403() throws Exception {
        UUID ftId = insertFailedTaskWithVersionDomain("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "tk-forbidden")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void takeover_nonExistentTask_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/failed-tasks/" + UUID.randomUUID() + "/takeover")
                        .header("Idempotency-Key", "tk-nf")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    // ==================== 重试 ====================

    @Test
    void retry_failedTask_succeeds() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId);
        insertAgentRun(sourceId, "CUSTOMER_SERVICE", "FAILED");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "rk-1")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask").isNotEmpty())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"))
                .andExpect(jsonPath("$.task").isNotEmpty())
                .andExpect(jsonPath("$.task.id").isNotEmpty())
                .andExpect(jsonPath("$.task.status").value("PENDING"));
    }

    @Test
    void retry_sameIdempotencyKey_replays() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId);
        insertAgentRun(sourceId, "CUSTOMER_SERVICE", "FAILED");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "rk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.failedTask.status").value("RETRY_SUBMITTED"));

        // 同 key 重放
        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "rk-replay")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isAccepted());
    }

    @Test
    void retry_versionConflict_returns409() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID ftId = insertFailedTaskWithSource("AGENT", 0, sourceId);
        insertAgentRun(sourceId, "CUSTOMER_SERVICE", "FAILED");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "rk-vc")
                        .header("If-Match", "999")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.current").isNotEmpty());
    }

    @Test
    void retry_nonFailedTask_returns409StateConflict() throws Exception {
        UUID ftId = insertTakenOverTask("AGENT");

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "rk-sc")
                        .header("If-Match", "1")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
    }

    @Test
    void retry_role002_agentDomain_returns403() throws Exception {
        UUID ftId = insertFailedTaskWithVersionDomain("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "rk-forbidden")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void retry_nonExistentTask_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/failed-tasks/" + UUID.randomUUID() + "/retry")
                        .header("Idempotency-Key", "rk-nf")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void retry_missingIdempotencyKey_returns400() throws Exception {
        UUID ftId = insertFailedTaskWithVersion("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-001")).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    // ==================== 跨 Tenant 隔离 ====================

    @Test
    void takeover_crossTenant_returns404() throws Exception {
        UUID ftId = insertFailedTaskWithVersion("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "ct-tk")
                        .header("If-Match", "0")
                        .with(authUserInTenant(TENANT_B, COMMUNITY_B, "ROLE-001")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void retry_crossTenant_returns404() throws Exception {
        UUID ftId = insertFailedTaskWithVersion("AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/retry")
                        .header("Idempotency-Key", "ct-rk")
                        .header("If-Match", "0")
                        .with(authUserInTenant(TENANT_B, COMMUNITY_B, "ROLE-001")).with(csrf()))
                .andExpect(status().isNotFound());
    }

    // ==================== Helpers ====================

    /** 插入 failed_task，sourceId 随机。 */
    private UUID insertFailedTask(String domain, String sourceType) {
        return insertFailedTaskWithSource(domain, 0, UUID.randomUUID());
    }

    private UUID insertFailedTaskRetryable(String domain, boolean retryable) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,retryable,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, UUID.randomUUID(), "AGENT_RUN", "agent_run", domain, "FAILED", 1, 10, retryable, 0L);
        return id;
    }

    private UUID insertFailedTaskWithVersion(String domain, long version) {
        return insertFailedTaskWithSource(domain, version, UUID.randomUUID());
    }

    private UUID insertFailedTaskWithSource(String domain, long version, UUID sourceId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,retryable,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, sourceId, "AGENT_RUN", "agent_run", domain, "FAILED", 1, 10, true, version);
        return id;
    }

    private UUID insertFailedTaskWithVersionDomain(String domain, long version) {
        return insertFailedTaskWithSource(domain, version, UUID.randomUUID());
    }

    private UUID insertTakenOverTask(String domain) {
        UUID id = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID takeoverWorkItemId = UUID.randomUUID();
        seed.update("INSERT INTO failed_task"
                        + "(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,"
                        + "status,attempts,max_attempts,retryable,"
                        + "takeover_by,takeover_at,takeover_work_item_id,"
                        + "version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NOW(),?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, sourceId, "AGENT_RUN", "agent_run", domain,
                "TAKEN_OVER", 1, 10, true,
                OPERATOR_ID, takeoverWorkItemId,
                1L);
        return id;
    }

    /** 插入真实 AgentRun（供 retry 来源查询）。 */
    private void insertAgentRun(UUID agentRunId, String agentType, String status) {
        seed.update("INSERT INTO agent_run"
                        + "(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                        + "payload_version,payload,registration_key,version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,?::jsonb,?,0,NOW(),NOW())",
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, agentRunId, agentType, status,
                "agent-run-v1", "{}", "test-src-" + agentRunId);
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
        return authUserInTenant(TENANT_A, COMMUNITY_A, roles);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authUserInTenant(
            UUID tenantId, UUID communityId, String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(tenantId, communityId, OPERATOR_ID));
        var sc = SecurityContextHolder.createEmptyContext();
        sc.setAuthentication(auth);
        return securityContext(sc);
    }
}
