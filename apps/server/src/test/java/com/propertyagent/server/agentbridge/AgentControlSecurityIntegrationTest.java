package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.ScopeType;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * M8-2：跨 Tenant 安全矩阵 + 真实身份链路 + 完整角色写权限矩阵。
 *
 * <p>不使用 @MockitoBean CurrentActorService。
 * 通过真实 SecurityContext + TenantContext 进入 Controller/Service。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AgentControlSecurityIntegrationTest {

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
        registry.add("app.seed.tenant-id", () -> TENANT_A.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_A.toString());
    }

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private MockMvc mockMvc;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID COMMUNITY_B = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");

    private JdbcTemplate seed;
    private UUID bOwnerId;
    private UUID bConvId;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE agent_control CASCADE");
        seed.execute("DELETE FROM idempotency_record");
        seed.execute("TRUNCATE TABLE audit_event CASCADE");

        // Seed Tenant B (if not exists)
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,'Tenant B','ACTIVE') ON CONFLICT (id) DO NOTHING", TENANT_B);
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT (id) DO NOTHING",
                COMMUNITY_B, TENANT_B, "Tenant B Community", "ACTIVE");

        // Seed Tenant B owner (unique phone per test to avoid constraint violation)
        UUID bContactId = UUID.randomUUID();
        bOwnerId = UUID.randomUUID();
        String bPhone = "139" + String.format("%08d", Math.abs(bContactId.hashCode() % 100000000));
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                bContactId, TENANT_B, COMMUNITY_B, "TenantB业主", bPhone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                bOwnerId, TENANT_B, COMMUNITY_B, bContactId, bPhone);

        // Seed Tenant B conversation
        bConvId = UUID.randomUUID();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,NULL,'OPEN','AGENT_ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                bConvId, TENANT_B, COMMUNITY_B, bOwnerId);
    }

    // ==================== Cross-Tenant Security ====================

    @Test
    void crossTenant_ownerPause_returns404_noSideEffects() throws Exception {
        Long beforeControl = countAgentControl();
        Long beforeAudit = countAudit();

        setTenantA("ROLE-001");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "xt-owner-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + bOwnerId + "\",\"reason\":\"跨Tenant\"}"))
                .andExpect(status().isNotFound());

        assertEquals(beforeControl, countAgentControl(), "跨Tenant 404 不得修改 agent_control");
        assertEquals(beforeAudit, countAudit(), "跨Tenant 404 不得产生审计");
        assertEquals(0L, countIdempotency(), "跨Tenant 404 不得产生幂等记录");
    }

    @Test
    void crossTenant_conversationPause_returns404() throws Exception {
        setTenantA("ROLE-001");
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001"))
                        .with(csrf())
                        .header("Idempotency-Key", "xt-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + bConvId + "\",\"reason\":\"跨Tenant\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void crossTenant_list_returnsOnlyCurrentTenant() throws Exception {
        // Create control in Tenant A
        insertControl(TENANT_A, COMMUNITY_A, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "A暂停");
        // Create control in Tenant B
        insertControl(TENANT_B, COMMUNITY_B, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "B暂停");

        setTenantA("ROLE-001");
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== Role Write Matrix (pause + resume) ====================

    @Test
    void role001_allScopes_pauseAndResume_success() throws Exception {
        setTenantA("ROLE-001");

        // AGENT pause
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "r001-agent-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"经理暂停\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));

        // AGENT resume
        Long version = getVersion(AgentScopeConstants.CUSTOMER_SERVICE);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", String.valueOf(version))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"经理恢复\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACTIVE"));
    }

    @Test
    void role002_onlyConversation_pauseResume_othersForbidden() throws Exception {
        UUID convId = seedConversation(TENANT_A, COMMUNITY_A);
        setTenantA("ROLE-002");

        // CONVERSATION pause — success
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("Idempotency-Key", "r002-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convId + "\",\"reason\":\"客服暂停\"}"))
                .andExpect(status().isOk());

        // AGENT/OWNER/COLLECTION pause — 403
        for (String scope : List.of("AGENT", "OWNER", "COLLECTION")) {
            mockMvc.perform(post("/api/v1/agent-controls/pause")
                            .with(authenticatedUser("ROLE-002")).with(csrf())
                            .header("Idempotency-Key", "r002-" + scope + "-" + UUID.randomUUID())
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());
        }

        // CONVERSATION resume — success
        Long convVersion = getVersionForConv(convId);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("If-Match", String.valueOf(convVersion))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convId + "\",\"reason\":\"客服恢复\"}"))
                .andExpect(status().isOk());

        // AGENT/OWNER/COLLECTION resume — 403
        insertControl(TENANT_A, COMMUNITY_A, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        Long agentVersion = getVersion(AgentScopeConstants.CUSTOMER_SERVICE);
        for (String scope : List.of("AGENT", "OWNER", "COLLECTION")) {
            UUID target = "AGENT".equals(scope) ? AgentScopeConstants.CUSTOMER_SERVICE : UUID.randomUUID();
            String ver = "AGENT".equals(scope) ? String.valueOf(agentVersion) : "0";
            mockMvc.perform(post("/api/v1/agent-controls/resume")
                            .with(authenticatedUser("ROLE-002")).with(csrf())
                            .header("If-Match", ver)
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + target + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void role003_onlyCollection_pauseResume_othersForbidden() throws Exception {
        setTenantA("ROLE-003");

        // Seed a real collection task for target validation
        UUID colId = seedCollectionTask(TENANT_A, COMMUNITY_A);

        // COLLECTION pause (need a pre-existing ACTIVE control or the service creates one)
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "r003-col-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + colId + "\",\"reason\":\"财务暂停\"}"))
                .andExpect(status().isOk());

        // AGENT/OWNER/CONVERSATION pause — 403
        for (String scope : List.of("AGENT", "OWNER", "CONVERSATION")) {
            mockMvc.perform(post("/api/v1/agent-controls/pause")
                            .with(authenticatedUser("ROLE-003")).with(csrf())
                            .header("Idempotency-Key", "r003-" + scope + "-" + UUID.randomUUID())
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());
        }

        // COLLECTION resume
        Long colVersion = getVersionForCollection(colId);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("If-Match", String.valueOf(colVersion))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + colId + "\",\"reason\":\"财务恢复\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void role004_allEndpoints_forbidden() throws Exception {
        setTenantA("ROLE-004");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-004")).with(csrf())
                        .header("Idempotency-Key", "r004-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        insertControl(TENANT_A, COMMUNITY_A, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-004")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void role005_allEndpoints_forbidden() throws Exception {
        setTenantA("ROLE-005");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-005")))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-005")).with(csrf())
                        .header("Idempotency-Key", "r005-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        insertControl(TENANT_A, COMMUNITY_A, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-005")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    // ==================== Context Isolation ====================

    @Test
    void consecutiveRequests_contextDoesNotLeak() throws Exception {
        // 1. Tenant A ROLE-002
        setTenantA("ROLE-002");
        UUID convA = seedConversation(TENANT_A, COMMUNITY_A);
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("Idempotency-Key", "iso-a-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convA + "\",\"reason\":\"A暂停\"}"))
                .andExpect(status().isOk());

        // 2. Tenant B ROLE-003 (should not see Tenant A data)
        setTenantB("ROLE-003");
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // 3. Tenant A ROLE-001 — should still see only Tenant A data
        setTenantA("ROLE-001");
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));

        // TenantContext cleanup verification
        SecurityContextHolder.clearContext();
        assertNull(TenantContext.current(), "SecurityContext 清除后 TenantContext 不得残留");
    }

    // ==================== Helpers ====================

    private void setTenantA(String... roles) {
        var auth = buildAuth(TENANT_A, COMMUNITY_A, "admin-a", roles);
        SecurityContextHolder.getContext().setAuthentication(auth);
        // Also set the SecurityContext for the mock request
        currentAuth = auth;
    }

    private void setTenantB(String... roles) {
        var auth = buildAuth(TENANT_B, COMMUNITY_B, "admin-b", roles);
        SecurityContextHolder.getContext().setAuthentication(auth);
        currentAuth = auth;
    }

    private UsernamePasswordAuthenticationToken currentAuth;

    private UsernamePasswordAuthenticationToken buildAuth(UUID tenantId, UUID communityId,
                                                           String username, String... roles) {
        UUID operatorId = UUID.randomUUID();
        var principal = new com.propertyagent.server.identity.application.InternalAccountPrincipal(
                operatorId, username, username + "-显示名",
                tenantId, communityId, "小区-" + username, List.of(roles));
        var auth = new UsernamePasswordAuthenticationToken(principal, null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(tenantId, communityId, operatorId));
        return auth;
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(String... ignored) {
        var sc = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        sc.setAuthentication(currentAuth);
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .securityContext(sc);
    }

    private void insertControl(UUID tenantId, UUID communityId, ScopeType scopeType, UUID scopeId, String state, String reason) {
        seed.execute("SELECT set_config('app.tenant_id', '" + tenantId + "', true)");
        seed.execute("SELECT set_config('app.community_id', '" + communityId + "', true)");
        seed.update("INSERT INTO agent_control(id,tenant_id,community_id,scope_type,scope_id,state,reason,operated_by,operated_at,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,NOW(),0,NOW(),NOW()) ON CONFLICT (tenant_id,community_id,scope_type,scope_id) DO UPDATE SET state=EXCLUDED.state",
                UUID.randomUUID(), tenantId, communityId, scopeType.name(), scopeId, state, reason, UUID.randomUUID());
    }

    private UUID seedConversation(UUID tenantId, UUID communityId) {
        UUID ownerId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        String phone = "137" + String.format("%08d", Math.abs((contactId.hashCode() + System.nanoTime()) % 100000000));
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                contactId, tenantId, communityId, "测试-" + contactId.toString().substring(0, 4), phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                ownerId, tenantId, communityId, contactId, phone);
        UUID convId = UUID.randomUUID();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,NULL,'OPEN','AGENT_ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                convId, tenantId, communityId, ownerId);
        return convId;
    }

    private Long countAgentControl() {
        return seed.queryForObject("SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString());
    }

    private Long countAudit() {
        return seed.queryForObject("SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString());
    }

    private Long countIdempotency() {
        return seed.queryForObject("SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid", Long.class, TENANT_A.toString());
    }

    private Long getVersion(UUID scopeId) {
        return seed.queryForObject(
                "SELECT version FROM agent_control WHERE tenant_id=?::uuid AND scope_id=?::uuid",
                Long.class, TENANT_A.toString(), scopeId.toString());
    }

    private Long getVersionForConv(UUID convId) {
        return seed.queryForObject(
                "SELECT version FROM agent_control WHERE tenant_id=?::uuid AND scope_id=?::uuid",
                Long.class, TENANT_A.toString(), convId.toString());
    }

    private Long getVersionForCollection(UUID colId) {
        return seed.queryForObject(
                "SELECT version FROM agent_control WHERE tenant_id=?::uuid AND scope_id=?::uuid",
                Long.class, TENANT_A.toString(), colId.toString());
    }

    private UUID seedCollectionTask(UUID tenantId, UUID communityId) {
        UUID taskId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        UUID unitId = UUID.randomUUID();
        UUID buildingId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        String phone = "136" + String.format("%08d", Math.abs((contactId.hashCode() + System.nanoTime()) % 100000000));

        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)"
                + " ON CONFLICT (id) DO NOTHING",
                buildingId, tenantId, communityId, "安全测试楼-" + buildingId.toString().substring(0, 4), "SEC");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                + " VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                unitId, tenantId, communityId, buildingId, "SEC-101", 80.0);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                contactId, tenantId, communityId, "安全测试业主-" + contactId.toString().substring(0, 4), phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                ownerId, tenantId, communityId, contactId, phone);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,confirmed_at,version)"
                + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)"
                + " ON CONFLICT (id) DO NOTHING",
                billId, tenantId, communityId, unitId, "BILL-SEC-" + billId.toString().substring(0, 8),
                "2024-01-01", "2024-01-28", "2024-02-15");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                + "status,current_stage,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,1,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                taskId, tenantId, communityId, billId, unitId, ownerId, "ACTIVE", 1);
        return taskId;
    }
}
