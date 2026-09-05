package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.shared.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * 通过真实 InternalAccountPrincipal + SecurityContext + TenantContext 进入 Controller/Service。</p>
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
    private UUID bColId;
    private UsernamePasswordAuthenticationToken currentAuth;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE agent_control CASCADE");
        seed.execute("DELETE FROM idempotency_record");
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        // Clean seed data in FK-safe order
        seed.execute("DELETE FROM conversation");
        seed.execute("DELETE FROM collection_task");
        seed.execute("DELETE FROM bill");
        seed.execute("DELETE FROM property_owner_binding");
        seed.execute("DELETE FROM property_unit");
        seed.execute("DELETE FROM building");
        seed.execute("DELETE FROM owner_account");
        seed.execute("DELETE FROM owner_contact");

        // Seed Tenant B
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,'Tenant B','ACTIVE') ON CONFLICT (id) DO NOTHING", TENANT_B);
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT (id) DO NOTHING",
                COMMUNITY_B, TENANT_B, "Tenant B Community", "ACTIVE");

        UUID bContactId = UUID.randomUUID();
        bOwnerId = UUID.randomUUID();
        String bPhone = "139" + String.format("%08d", Math.abs(bContactId.hashCode() % 100000000));
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                bContactId, TENANT_B, COMMUNITY_B, "TenantB业主", bPhone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                bOwnerId, TENANT_B, COMMUNITY_B, bContactId, bPhone);

        bConvId = UUID.randomUUID();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,NULL,'OPEN','AGENT_ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                bConvId, TENANT_B, COMMUNITY_B, bOwnerId);

        // Tenant B collection task — use unique building code per tenant
        bColId = seedCollectionTaskForTenant(TENANT_B, COMMUNITY_B, "B");
    }

    private UUID seedCollectionTaskForTenant(UUID tenantId, UUID communityId, String prefix) {
        UUID taskId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        UUID unitId = UUID.randomUUID();
        UUID buildingId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        String phone = "136" + String.format("%08d", Math.abs((contactId.hashCode() + System.nanoTime()) % 100000000));
        String uniqueSuffix = buildingId.toString().substring(0, 8);
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)"
                + " ON CONFLICT (id) DO NOTHING",
                buildingId, tenantId, communityId, prefix + "楼-" + uniqueSuffix, prefix + uniqueSuffix);
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                + " VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                unitId, tenantId, communityId, buildingId, prefix + "-101", 80.0);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                contactId, tenantId, communityId, prefix + "业主", phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                ownerId, tenantId, communityId, contactId, phone);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,confirmed_at,version)"
                + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)"
                + " ON CONFLICT (id) DO NOTHING",
                billId, tenantId, communityId, unitId, "BILL-" + prefix + "-" + billId.toString().substring(0, 8),
                "2024-01-01", "2024-01-28", "2024-02-15");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                + "status,current_stage,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,1,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                taskId, tenantId, communityId, billId, unitId, ownerId, "ACTIVE", 1);
        return taskId;
    }

    // ==================== 1. Cross-Tenant: all 3 scopes pause 404 ====================

    @Test
    void crossTenant_ownerPause_returns404_noSideEffects() throws Exception {
        assertNoSideEffects(() ->
                mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-owner-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + bOwnerId + "\",\"reason\":\"跨Tenant\"}"))
                        .andExpect(status().isNotFound()));
    }

    @Test
    void crossTenant_conversationPause_returns404() throws Exception {
        assertNoSideEffects(() ->
                mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + bConvId + "\",\"reason\":\"跨Tenant\"}"))
                        .andExpect(status().isNotFound()));
    }

    @Test
    void crossTenant_collectionPause_returns404() throws Exception {
        assertNoSideEffects(() ->
                mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-col-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + bColId + "\",\"reason\":\"跨Tenant\"}"))
                        .andExpect(status().isNotFound()));
    }

    // ==================== 2. Cross-Tenant: all 3 scopes resume 404 ====================

    @Test
    void crossTenant_ownerResume_returns404_noSideEffects() throws Exception {
        assertNoSideEffects(() ->
                mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + bOwnerId + "\",\"reason\":\"跨Tenant resume\"}"))
                        .andExpect(status().isNotFound()));
    }

    @Test
    void crossTenant_conversationResume_returns404() throws Exception {
        assertNoSideEffects(() ->
                mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + bConvId + "\",\"reason\":\"跨Tenant resume\"}"))
                        .andExpect(status().isNotFound()));
    }

    @Test
    void crossTenant_collectionResume_returns404() throws Exception {
        assertNoSideEffects(() ->
                mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + bColId + "\",\"reason\":\"跨Tenant resume\"}"))
                        .andExpect(status().isNotFound()));
    }

    // ==================== 3. Cross-Tenant vs random UUID: identical ProblemDetails ====================

    @Test
    void crossTenant_ownerPause_matchesRandomUuidResponse() throws Exception {
        setTenantA("ROLE-001");
        var mapper = new tools.jackson.databind.ObjectMapper();

        String crossTenantBody = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-match1-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + bOwnerId + "\",\"reason\":\"跨Tenant\"}"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        String randomBody = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-match2-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机UUID\"}"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        var crossJson = mapper.readTree(crossTenantBody);
        var randomJson = mapper.readTree(randomBody);

        // Compare ALL stable ProblemDetails fields — must be identical (no existence leak)
        // Ignored fields: instance (contains request path, always same anyway)
        assertEquals(crossJson.get("type").asText(), randomJson.get("type").asText(),
                "type 必须一致");
        assertEquals(crossJson.get("title").asText(), randomJson.get("title").asText(),
                "title 必须一致");
        assertEquals(crossJson.get("status").asInt(), randomJson.get("status").asInt(),
                "status 必须一致");
        assertEquals(crossJson.get("code").asText(), randomJson.get("code").asText(),
                "code 必须一致");
        // detail must be identical — same error message for "not found" vs "cross tenant"
        assertEquals(crossJson.get("detail").asText(), randomJson.get("detail").asText(),
                "detail 必须完全一致，不能泄露资源存在性差异");
    }

    // ==================== 4. list isolation ====================

    @Test
    void crossTenant_list_returnsOnlyCurrentTenant() throws Exception {
        insertControl(TENANT_A, COMMUNITY_A, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "A暂停");
        insertControl(TENANT_B, COMMUNITY_B, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "B暂停");

        setTenantA("ROLE-001");
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 5. ROLE-001: all 4 scopes pause + resume ====================

    @Test
    void role001_allScopes_pauseAndResume_success() throws Exception {
        setTenantA("ROLE-001");
        UUID ownerId = seedOwnerAccount(TENANT_A, COMMUNITY_A);
        UUID convId = seedConversation(TENANT_A, COMMUNITY_A);
        UUID colId = seedCollectionTask(TENANT_A, COMMUNITY_A);

        // AGENT
        pauseAndResume("AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "AGENT 暂停", "AGENT 恢复");
        // OWNER
        pauseAndResume("OWNER", ownerId, "OWNER 暂停", "OWNER 恢复");
        // CONVERSATION
        pauseAndResume("CONVERSATION", convId, "CONVERSATION 暂停", "CONVERSATION 恢复");
        // COLLECTION
        pauseAndResume("COLLECTION", colId, "COLLECTION 暂停", "COLLECTION 恢复");
    }

    // ==================== 6. ROLE-003: COLLECTION success, AGENT/OWNER/CONVERSATION 403 ====================

    @Test
    void role003_onlyCollection_pauseResume_othersForbidden() throws Exception {
        setTenantA("ROLE-003");
        UUID colId = seedCollectionTask(TENANT_A, COMMUNITY_A);

        // COLLECTION pause + resume success
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "r003-col-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + colId + "\",\"reason\":\"财务暂停\"}"))
                .andExpect(status().isOk());

        Long colVersion = getVersionForCollection(colId);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("If-Match", String.valueOf(colVersion))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + colId + "\",\"reason\":\"财务恢复\"}"))
                .andExpect(status().isOk());

        // AGENT/OWNER/CONVERSATION pause AND resume — all 403
        for (String scope : List.of("AGENT", "OWNER", "CONVERSATION")) {
            mockMvc.perform(post("/api/v1/agent-controls/pause")
                            .with(authenticatedUser("ROLE-003")).with(csrf())
                            .header("Idempotency-Key", "r003-" + scope + "-p-" + UUID.randomUUID())
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/agent-controls/resume")
                            .with(authenticatedUser("ROLE-003")).with(csrf())
                            .header("If-Match", "0")
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    // ==================== 7. ROLE-002 + ROLE-003: union ====================

    @Test
    void role002plus003_conversationAndCollection_success_agentAndOwner_forbidden() throws Exception {
        setTenantA("ROLE-002", "ROLE-003");
        UUID convId = seedConversation(TENANT_A, COMMUNITY_A);
        UUID colId = seedCollectionTask(TENANT_A, COMMUNITY_A);

        // CONVERSATION pause + resume
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "union-conv-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convId + "\",\"reason\":\"联合暂停\"}"))
                .andExpect(status().isOk());

        Long convV = getVersionForConv(convId);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")).with(csrf())
                        .header("If-Match", String.valueOf(convV))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convId + "\",\"reason\":\"联合恢复\"}"))
                .andExpect(status().isOk());

        // COLLECTION pause + resume
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "union-col-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + colId + "\",\"reason\":\"联合暂停\"}"))
                .andExpect(status().isOk());

        Long colV = getVersionForCollection(colId);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-002", "ROLE-003")).with(csrf())
                        .header("If-Match", String.valueOf(colV))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + colId + "\",\"reason\":\"联合恢复\"}"))
                .andExpect(status().isOk());

        // AGENT/OWNER pause AND resume — 403
        for (String scope : List.of("AGENT", "OWNER")) {
            mockMvc.perform(post("/api/v1/agent-controls/pause")
                            .with(authenticatedUser("ROLE-002", "ROLE-003")).with(csrf())
                            .header("Idempotency-Key", "union-" + scope + "-p-" + UUID.randomUUID())
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/agent-controls/resume")
                            .with(authenticatedUser("ROLE-002", "ROLE-003")).with(csrf())
                            .header("If-Match", "0")
                            .contentType("application/json")
                            .content("{\"scopeType\":\"" + scope + "\",\"scopeId\":\""
                                    + UUID.randomUUID() + "\",\"reason\":\"无权\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    // ==================== 8. ROLE-004/005: list/pause/resume all 403 ====================

    @Test
    void role004_allEndpoints_forbidden() throws Exception {
        setTenantA("ROLE-004");
        assertAllEndpointsForbidden();
    }

    @Test
    void role005_allEndpoints_forbidden() throws Exception {
        setTenantA("ROLE-005");
        assertAllEndpointsForbidden();
    }

    // ==================== 9. Context isolation: A writes → B writes → A queries ====================

    @Test
    void consecutiveRequests_contextDoesNotLeak() throws Exception {
        // Capture Tenant A operator identity before first request
        setTenantA("ROLE-002");
        var authA1 = (com.propertyagent.server.identity.application.InternalAccountPrincipal)
                currentAuth.getPrincipal();
        UUID operatorA1 = authA1.accountId();

        // 1. Tenant A ROLE-002: pause CONVERSATION
        UUID convA = seedConversation(TENANT_A, COMMUNITY_A);
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-002")).with(csrf())
                        .header("Idempotency-Key", "iso-a-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"CONVERSATION\",\"scopeId\":\""
                                + convA + "\",\"reason\":\"A暂停\"}"))
                .andExpect(status().isOk());

        // Verify Tenant A audit: tenantId, communityId, actorId, businessDomain
        var auditA = seed.queryForMap(
                "SELECT tenant_id, community_id, actor_id, business_domain FROM audit_event"
                        + " WHERE tenant_id=?::uuid AND business_domain='CUSTOMER_SERVICE'",
                TENANT_A.toString());
        assertEquals(TENANT_A, auditA.get("tenant_id"));
        assertEquals(COMMUNITY_A, auditA.get("community_id"));
        assertEquals(operatorA1, auditA.get("actor_id"));
        assertEquals("CUSTOMER_SERVICE", auditA.get("business_domain"));

        // Capture Tenant B operator identity
        setTenantB("ROLE-003");
        var authB = (com.propertyagent.server.identity.application.InternalAccountPrincipal)
                currentAuth.getPrincipal();
        UUID operatorB = authB.accountId();
        assertNotEquals(operatorA1, operatorB, "不同 Tenant 的 operatorId 应不同");

        // 2. Tenant B ROLE-003: pause COLLECTION
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "iso-b-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"COLLECTION\",\"scopeId\":\""
                                + bColId + "\",\"reason\":\"B暂停\"}"))
                .andExpect(status().isOk());

        // Verify Tenant B audit: separate tenantId, different actorId
        var auditB = seed.queryForMap(
                "SELECT tenant_id, community_id, actor_id, business_domain FROM audit_event"
                        + " WHERE tenant_id=?::uuid",
                TENANT_B.toString());
        assertEquals(TENANT_B, auditB.get("tenant_id"));
        assertEquals(COMMUNITY_B, auditB.get("community_id"));
        assertEquals(operatorB, auditB.get("actor_id"));
        assertEquals("COLLECTION", auditB.get("business_domain"));

        // Verify Tenant A audit unchanged (still exactly 1)
        Long aAuditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, aAuditCount, "Tenant A 审计不应增加");

        // 3. Tenant A ROLE-001: list — should see only Tenant A data
        setTenantA("ROLE-001");
        var authA2 = (com.propertyagent.server.identity.application.InternalAccountPrincipal)
                currentAuth.getPrincipal();
        assertEquals(TENANT_A, authA2.tenantId(), "第三段 TenantContext 不得串线");
        assertTrue(authA2.roles().contains("ROLE-001"), "第三段角色应为 ROLE-001");

        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));

        // Cleanup and verify no leak
        SecurityContextHolder.clearContext();
        assertNull(TenantContext.current(), "清理后 TenantContext 不得残留");
    }

    // ==================== 10. 403 路径无副作用详细断言 ====================

    @Test
    void role003_pauseAgent_forbidden_noSideEffects() throws Exception {
        Long controlBefore = countAgentControl();
        Long auditBefore = countAudit();
        Long idemBefore = countIdempotency();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-003")).with(csrf())
                        .header("Idempotency-Key", "r003-agent-noeffect-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        assertEquals(controlBefore, countAgentControl(), "403 不得修改 agent_control 数量");
        assertEquals(auditBefore, countAudit(), "403 不得产生越权成功审计");
        assertEquals(idemBefore, countIdempotency(), "403 不得产生幂等记录");
    }

    @Test
    void role004_pause_forbidden_noSideEffects() throws Exception {
        Long controlBefore = countAgentControl();
        Long auditBefore = countAudit();
        Long idemBefore = countIdempotency();

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-004")).with(csrf())
                        .header("Idempotency-Key", "r004-noeffect-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        assertEquals(controlBefore, countAgentControl(), "ROLE-004 403 不得修改 agent_control");
        assertEquals(auditBefore, countAudit(), "ROLE-004 403 不得产生审计");
        assertEquals(idemBefore, countIdempotency(), "ROLE-004 403 不得产生幂等记录");
    }

    // ==================== 11. 拒绝路径重试仍为稳定 403 ====================

    @Test
    void role004_pause_retrySameKey_stable403() throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-004")).with(csrf())
                        .header("Idempotency-Key", "stable-r004-key")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        // 同 Key 重试仍为 403，不得变成 TASK_IN_PROGRESS
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-004")).with(csrf())
                        .header("Idempotency-Key", "stable-r004-key")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    // ==================== 12. 跨 Tenant ProblemDetails 全字段比较 ====================

    @Test
    void crossTenant_pauseProblemDetails_matchesRandomUuid() throws Exception {
        setTenantA("ROLE-001");
        ObjectMapper mapper = new ObjectMapper();

        String crossTenantBody = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-pd1-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + bOwnerId + "\",\"reason\":\"跨Tenant\"}"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        String randomBody = mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "xt-pd2-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机UUID\"}"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        JsonNode crossJson = mapper.readTree(crossTenantBody);
        JsonNode randomJson = mapper.readTree(randomBody);

        assertEquals(crossJson.get("type").asText(), randomJson.get("type").asText(), "type 必须一致");
        assertEquals(crossJson.get("title").asText(), randomJson.get("title").asText(), "title 必须一致");
        assertEquals(crossJson.get("status").asInt(), randomJson.get("status").asInt(), "status 必须一致");
        assertEquals(crossJson.get("code").asText(), randomJson.get("code").asText(), "code 必须一致");
        assertEquals(crossJson.get("detail").asText(), randomJson.get("detail").asText(), "detail 必须一致");
    }

    @Test
    void crossTenant_resumeProblemDetails_matchesRandomUuid() throws Exception {
        setTenantA("ROLE-001");
        ObjectMapper mapper = new ObjectMapper();

        // Seed Tenant B's PAUSED control directly (superuser SQL bypasses RLS)
        UUID bControlId = UUID.randomUUID();
        seed.execute("SELECT set_config('app.tenant_id', '" + TENANT_B + "', true)");
        seed.execute("SELECT set_config('app.community_id', '" + COMMUNITY_B + "', true)");
        seed.update("INSERT INTO agent_control(id,tenant_id,community_id,scope_type,scope_id,state,reason,operated_by,operated_at,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'PAUSED','测试暂停',?,NOW(),0,NOW(),NOW())"
                + " ON CONFLICT (tenant_id,community_id,scope_type,scope_id) DO UPDATE SET state='PAUSED',version=0",
                bControlId, TENANT_B, COMMUNITY_B, "OWNER", bOwnerId, UUID.randomUUID());
        seed.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
        seed.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");

        // Tenant A tries to resume Tenant B's OWNER → 404
        String crossTenantBody = mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + bOwnerId + "\",\"reason\":\"跨Tenant resume\"}"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        // Tenant A tries to resume a random UUID → 404
        String randomBody = mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"OWNER\",\"scopeId\":\""
                                + UUID.randomUUID() + "\",\"reason\":\"随机UUID resume\"}"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        JsonNode crossJson = mapper.readTree(crossTenantBody);
        JsonNode randomJson = mapper.readTree(randomBody);

        assertEquals(crossJson.get("type").asText(), randomJson.get("type").asText(), "type 必须一致");
        assertEquals(crossJson.get("title").asText(), randomJson.get("title").asText(), "title 必须一致");
        assertEquals(crossJson.get("status").asInt(), randomJson.get("status").asInt(), "status 必须一致");
        assertEquals(crossJson.get("code").asText(), randomJson.get("code").asText(), "code 必须一致");
        assertEquals(crossJson.get("detail").asText(), randomJson.get("detail").asText(), "detail 必须一致");

        // Verify Tenant B control unchanged
        Long bVersion = seed.queryForObject(
                "SELECT version FROM agent_control WHERE id=?", Long.class, bControlId);
        assertEquals(0L, bVersion, "跨 Tenant resume 不得改变 Tenant B 的 control");
    }

    // ==================== Helpers ====================

    private void pauseAndResume(String scopeType, UUID scopeId, String pauseReason, String resumeReason)
            throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "r001-" + scopeType + "-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"" + scopeType + "\",\"scopeId\":\""
                                + scopeId + "\",\"reason\":\"" + pauseReason + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAUSED"));

        Long version = getVersionForScope(scopeType, scopeId);
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("If-Match", String.valueOf(version))
                        .contentType("application/json")
                        .content("{\"scopeType\":\"" + scopeType + "\",\"scopeId\":\""
                                + scopeId + "\",\"reason\":\"" + resumeReason + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACTIVE"));
    }

    @FunctionalInterface
    interface MvcAction { void perform() throws Exception; }

    private void assertNoSideEffects(MvcAction action) throws Exception {
        Long beforeControl = countAgentControl();
        Long beforeAudit = countAudit();
        Long beforeIdem = countIdempotency();

        setTenantA("ROLE-001");
        action.perform();

        assertEquals(beforeControl, countAgentControl(), "拒绝路径不得修改 agent_control");
        assertEquals(beforeAudit, countAudit(), "拒绝路径不得产生审计");
        assertEquals(beforeIdem, countIdempotency(), "拒绝路径不得产生幂等记录");
    }

    private void assertAllEndpointsForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/agent-controls")
                        .with(authenticatedUser()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser()).with(csrf())
                        .header("Idempotency-Key", "f-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());

        insertControl(TENANT_A, COMMUNITY_A, ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        mockMvc.perform(post("/api/v1/agent-controls/resume")
                        .with(authenticatedUser()).with(csrf())
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content("{\"scopeType\":\"AGENT\",\"scopeId\":\""
                                + AgentScopeConstants.CUSTOMER_SERVICE + "\",\"reason\":\"无权\"}"))
                .andExpect(status().isForbidden());
    }

    private void setTenantA(String... roles) {
        currentAuth = buildAuth(TENANT_A, COMMUNITY_A, "admin-a", roles);
        SecurityContextHolder.getContext().setAuthentication(currentAuth);
    }

    private void setTenantB(String... roles) {
        currentAuth = buildAuth(TENANT_B, COMMUNITY_B, "admin-b", roles);
        SecurityContextHolder.getContext().setAuthentication(currentAuth);
    }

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

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(String... roles) {
        // Build a fresh SecurityContext per request to avoid stale shared state
        UUID tid, cid, operatorId;
        if (currentAuth != null && currentAuth.getDetails() instanceof TenantContext tc) {
            tid = tc.tenantId();
            cid = tc.communityId();
            operatorId = tc.operatorId();
        } else {
            tid = TENANT_A;
            cid = COMMUNITY_A;
            operatorId = UUID.randomUUID();
        }
        // When roles are explicitly passed, use them; otherwise inherit from currentAuth
        String[] effectiveRoles;
        if (roles != null && roles.length > 0) {
            effectiveRoles = roles;
        } else if (currentAuth != null) {
            effectiveRoles = currentAuth.getAuthorities().stream()
                    .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                    .toArray(String[]::new);
        } else {
            effectiveRoles = new String[]{"ROLE-001"};
        }
        var principal = new com.propertyagent.server.identity.application.InternalAccountPrincipal(
                operatorId, "request-user", "request-user-显示名",
                tid, cid, "小区-request-user", List.of(effectiveRoles));
        var auth = new UsernamePasswordAuthenticationToken(principal, null,
                java.util.Arrays.stream(effectiveRoles)
                        .map(r -> (org.springframework.security.core.GrantedAuthority) () -> r)
                        .toList());
        auth.setDetails(new TenantContext(tid, cid, operatorId));
        var sc = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        sc.setAuthentication(auth);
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

    private UUID seedOwnerAccount(UUID tenantId, UUID communityId) {
        UUID ownerId = UUID.randomUUID();
        UUID contactId = UUID.randomUUID();
        String phone = "135" + String.format("%08d", Math.abs((contactId.hashCode() + System.nanoTime()) % 100000000));
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                contactId, tenantId, communityId, "测试-" + contactId.toString().substring(0, 4), phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'$2a$10$test','ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                ownerId, tenantId, communityId, contactId, phone);
        return ownerId;
    }

    private UUID seedConversation(UUID tenantId, UUID communityId) {
        UUID ownerId = seedOwnerAccount(tenantId, communityId);
        UUID convId = UUID.randomUUID();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,NULL,'OPEN','AGENT_ACTIVE',0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                convId, tenantId, communityId, ownerId);
        return convId;
    }

    private UUID seedCollectionTask(UUID tenantId, UUID communityId) {
        return seedCollectionTaskForTenant(tenantId, communityId, "A");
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

    private Long getVersionForScope(String scopeType, UUID scopeId) {
        return seed.queryForObject(
                "SELECT version FROM agent_control WHERE tenant_id=?::uuid AND scope_type=? AND scope_id=?::uuid",
                Long.class, TENANT_A.toString(), scopeType, scopeId.toString());
    }

    private Long getVersionForConv(UUID convId) {
        return getVersionForScope("CONVERSATION", convId);
    }

    private Long getVersionForCollection(UUID colId) {
        return getVersionForScope("COLLECTION", colId);
    }

    private void pauseForResume(String scopeType, UUID scopeId) throws Exception {
        mockMvc.perform(post("/api/v1/agent-controls/pause")
                        .with(authenticatedUser("ROLE-001")).with(csrf())
                        .header("Idempotency-Key", "pause-for-resume-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content("{\"scopeType\":\"" + scopeType + "\",\"scopeId\":\""
                                + scopeId + "\",\"reason\":\"测试暂停\"}"))
                .andExpect(status().isOk());
    }
}
