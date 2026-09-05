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

    // ==================== TEST-SEC-006: 跨 Tenant 与不存在逐字段一致 ====================

    @Test
    void crossTenant_takeover_matchesRandomUuidResponse() throws Exception {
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

        assertEquals(404, crossTenant.getStatus(), "跨 Tenant 必须 404");
        assertEquals(404, randomUuid.getStatus(), "随机 UUID 必须 404");

        JsonNode crossJson = MAPPER.readTree(crossTenant.getContentAsString());
        JsonNode missingJson = MAPPER.readTree(randomUuid.getContentAsString());
        assertEquals(crossJson.get("detail").asText(), missingJson.get("detail").asText(),
                "跨租户与不存在的 detail 必须一致");
    }

    @Test
    void crossTenant_retry_matchesRandomUuidResponse() throws Exception {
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

        assertEquals(404, crossTenant.getStatus());
        assertEquals(404, randomUuid.getStatus());

        JsonNode crossJson = MAPPER.readTree(crossTenant.getContentAsString());
        JsonNode missingJson = MAPPER.readTree(randomUuid.getContentAsString());
        assertEquals(crossJson.get("detail").asText(), missingJson.get("detail").asText());
    }

    @Test
    void crossTenant_getEvent_matchesRandomUuidResponse() throws Exception {
        UUID eventId = insertAuditEvent(TENANT_A, "AGENT");

        MockHttpServletResponse crossTenant = mockMvc.perform(
                        get("/api/v1/audit-events/" + eventId)
                                .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)))
                .andReturn().getResponse();

        MockHttpServletResponse randomUuid = mockMvc.perform(
                        get("/api/v1/audit-events/" + UUID.randomUUID())
                                .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)))
                .andReturn().getResponse();

        assertEquals(404, crossTenant.getStatus());
        assertEquals(404, randomUuid.getStatus());
    }

    // ==================== TEST-AGT-001: 角色域越权 ====================

    @Test
    void roleDomain_takeover_role002_agentDomain_returns403() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "forbidden-key")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-002", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void roleDomain_takeover_role003_agentDomain_returns403() throws Exception {
        UUID ftId = insertFailedTask(TENANT_A, COMMUNITY_A, "AGENT", 0);

        mockMvc.perform(post("/api/v1/failed-tasks/" + ftId + "/takeover")
                        .header("Idempotency-Key", "forbidden-key-003")
                        .header("If-Match", "0")
                        .with(authenticatedUser("ROLE-003", TENANT_A, COMMUNITY_A)).with(csrf()))
                .andExpect(status().isForbidden());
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

    // ==================== 连续请求无上下文泄漏 ====================

    @Test
    void consecutiveRequests_noContextLeak() throws Exception {
        insertFailedTask(TENANT_A, COMMUNITY_A, "CUSTOMER_SERVICE", 0);
        insertFailedTask(TENANT_B, COMMUNITY_B, "AGENT", 0);

        JsonNode jsonA = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonA.get("total").asInt());

        JsonNode jsonB = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_B, COMMUNITY_B)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonB.get("total").asInt());

        JsonNode jsonA2 = MAPPER.readTree(
                mockMvc.perform(get("/api/v1/failed-tasks")
                                .with(authenticatedUser("ROLE-001", TENANT_A, COMMUNITY_A)))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        assertEquals(1, jsonA2.get("total").asInt());
    }

    // ==================== Helpers ====================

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
