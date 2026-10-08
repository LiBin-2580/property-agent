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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M8-5b：审计权限与业务追溯集成测试（MockMvc + 真实认证 + 真实 PostgreSQL）。
 *
 * <p>覆盖：四角色查询矩阵、SECURITY 特殊规则、跨 Tenant 404、域访问拒绝。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AuditEventQueryIntegrationTest {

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
        setContextAndMock("ROLE-001");
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        // Create Tenant B for cross-tenant tests
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING",
                TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B");
    }

    // ==================== 角色域裁剪 ====================

    @Test
    void list_role001_seesAllDomains() throws Exception {
        appendEvent("AGENT", "AGENT", OPERATOR_ID);
        appendEvent("CUSTOMER_SERVICE", "STAFF", OPERATOR_ID);
        appendEvent("BILLING", "STAFF", OPERATOR_ID);
        appendEvent("SECURITY", "SYSTEM", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4));
    }

    @Test
    void list_role002_seesOnlyCustomerService() throws Exception {
        appendEvent("AGENT", "AGENT", OPERATOR_ID);
        appendEvent("CUSTOMER_SERVICE", "STAFF", OPERATOR_ID);
        appendEvent("BILLING", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void list_role003_seesBillingAndCollection() throws Exception {
        appendEvent("AGENT", "AGENT", OPERATOR_ID);
        appendEvent("BILLING", "STAFF", OPERATOR_ID);
        appendEvent("COLLECTION", "STAFF", OPERATOR_ID);
        appendEvent("CUSTOMER_SERVICE", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void list_role002and003_unionDomains() throws Exception {
        appendEvent("CUSTOMER_SERVICE", "STAFF", OPERATOR_ID);
        appendEvent("BILLING", "STAFF", OPERATOR_ID);
        appendEvent("COLLECTION", "STAFF", OPERATOR_ID);
        appendEvent("AGENT", "AGENT", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-002", "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
    }

    // ==================== SECURITY 域特殊规则 ====================

    @Test
    void list_securityRole001_seesAllSecurityEvents() throws Exception {
        UUID otherUser = UUID.fromString("66666666-6666-6666-6666-666666666666");
        appendEvent("SECURITY", "SYSTEM", OPERATOR_ID);
        appendEvent("SECURITY", "SYSTEM", otherUser);

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("businessDomain", "SECURITY")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void list_securityRole002_onlyOwnEvents() throws Exception {
        UUID otherUser = UUID.fromString("66666666-6666-6666-6666-666666666666");
        appendEvent("SECURITY", "SYSTEM", OPERATOR_ID);
        appendEvent("SECURITY", "SYSTEM", otherUser);

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("businessDomain", "SECURITY")
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)); // 只看到自己的
    }

    // ==================== 错误域不扩大权限 ====================

    @Test
    void list_invalidDomain_returnsEmpty() throws Exception {
        appendEvent("AGENT", "AGENT", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("businessDomain", "NONEXISTENT")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void list_role002_requestingBillingDomain_returnsEmpty() throws Exception {
        appendEvent("BILLING", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("businessDomain", "BILLING")
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    // ==================== 跨 Tenant 隔离 ====================

    @Test
    void list_tenantIsolation_tenantASeesOnlyOwnData() throws Exception {
        appendEvent("AGENT", "AGENT", OPERATOR_ID);
        // Tenant B 的审计事件
        appendEventForTenant("AGENT", "STAFF", UUID.randomUUID(), TENANT_B, COMMUNITY_B);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 详情 ====================

    @Test
    void getEvent_existing_returnsFullDetail() throws Exception {
        UUID eventId = appendEvent("AGENT", "AGENT", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.businessDomain").value("AGENT"))
                .andExpect(jsonPath("$.action").value("TEST_ACTION"))
                .andExpect(jsonPath("$.correlationId").value("test-correlation"));
    }

    @Test
    void getEvent_notFound_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/audit-events/" + UUID.randomUUID())
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isNotFound());
    }

    @Test
    void getEvent_crossTenant_returns404() throws Exception {
        UUID eventId = appendEventForTenant("AGENT", "STAFF", UUID.randomUUID(), TENANT_B, COMMUNITY_B);

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isNotFound());
    }

    @Test
    void getEvent_role002_accessingAgentDomain_returns404() throws Exception {
        UUID eventId = appendEvent("AGENT", "AGENT", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-002")))
                .andExpect(status().isNotFound());
    }

    // ==================== 时间范围过滤 ====================

    @Test
    void list_withTimeRange_filtersCorrectly() throws Exception {
        appendEvent("AGENT", "AGENT", OPERATOR_ID);

        Instant now = Instant.now();
        mockMvc.perform(get("/api/v1/audit-events")
                        .param("from", now.minusSeconds(60).toString())
                        .param("to", now.plusSeconds(60).toString())
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== ROLE-004 WORK_ORDER ownership ====================

    @Test
    void list_role004_ownWorkOrder_success() throws Exception {
        appendEvent("WORK_ORDER", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void list_role004_othersWorkOrder_notVisible() throws Exception {
        UUID otherUser = UUID.fromString("66666666-6666-6666-6666-666666666666");
        appendEvent("WORK_ORDER", "STAFF", otherUser);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void getEvent_role004_ownWorkOrder_success() throws Exception {
        UUID eventId = appendEvent("WORK_ORDER", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()));
    }

    @Test
    void getEvent_role004_othersWorkOrder_returns404() throws Exception {
        UUID otherUser = UUID.fromString("66666666-6666-6666-6666-666666666666");
        UUID eventId = appendEvent("WORK_ORDER", "STAFF", otherUser);

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-004")))
                .andExpect(status().isNotFound());
    }

    // ==================== ROLE-001 admin SECURITY detail ====================

    @Test
    void getEvent_role001_otherActorSecurity_success() throws Exception {
        UUID otherUser = UUID.fromString("66666666-6666-6666-6666-666666666666");
        UUID eventId = appendEvent("SECURITY", "SYSTEM", otherUser);

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()));
    }

    // ==================== Non-admin default list includes own SECURITY ====================

    @Test
    void list_role004_defaultList_includesOwnSecurity() throws Exception {
        appendEvent("SECURITY", "SYSTEM", OPERATOR_ID);
        appendEvent("WORK_ORDER", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void list_role004_defaultList_excludesOthersSecurity() throws Exception {
        UUID otherUser = UUID.fromString("66666666-6666-6666-6666-666666666666");
        appendEvent("SECURITY", "SYSTEM", otherUser);
        appendEvent("WORK_ORDER", "STAFF", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/audit-events").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== context is object, not string ====================

    @Test
    void getEvent_contextIsObject() throws Exception {
        UUID eventId = appendEventWithContext("AGENT", "AGENT", OPERATOR_ID, "{\"key\":\"value\"}");

        mockMvc.perform(get("/api/v1/audit-events/" + eventId).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.context").isMap())
                .andExpect(jsonPath("$.context.key").value("value"));
    }

    // ==================== Invalid actorId → 400 ====================

    @Test
    void list_invalidActorId_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/audit-events")
                        .param("actorId", "not-a-uuid")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest());
    }

    // ==================== Valid actorId filter ====================

    @Test
    void list_validActorId_filtersByActor() throws Exception {
        UUID actorA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID actorB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        appendEvent("AGENT", "STAFF", actorA);
        appendEvent("AGENT", "STAFF", actorB);

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("actorId", actorA.toString())
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].actorId").value(actorA.toString()));
    }

    @Test
    void list_validActorId_nonAdmin_filtersWithinAllowedDomains() throws Exception {
        UUID actorA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID actorB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        appendEvent("CUSTOMER_SERVICE", "STAFF", actorA);
        appendEvent("CUSTOMER_SERVICE", "STAFF", actorB);
        appendEvent("AGENT", "STAFF", actorA); // outside ROLE-002 domain

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("actorId", actorA.toString())
                        .with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].actorId").value(actorA.toString()));
    }

    // ==================== Multi-role union + pagination + stable sort ====================

    @Test
    void list_multiRoleUnion_stableSort_pagination() throws Exception {
        // ROLE-002 = CUSTOMER_SERVICE, ROLE-004 = WORK_ORDER
        UUID id1 = appendEvent("CUSTOMER_SERVICE", "STAFF", OPERATOR_ID);
        UUID id2 = appendEvent("WORK_ORDER", "STAFF", OPERATOR_ID);
        UUID id3 = appendEvent("CUSTOMER_SERVICE", "STAFF", OPERATOR_ID);
        appendEvent("AGENT", "AGENT", OPERATOR_ID); // not in either domain

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("limit", "2")
                        .param("offset", "0")
                        .with(authenticatedUser("ROLE-002", "ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    // ==================== P016-B02-C02：按账号查看最近成功登录 ====================

    @Test
    void list_loginHistory_filtersByObjectTypeAndObjectId() throws Exception {
        UUID accountA = UUID.randomUUID();
        UUID accountB = UUID.randomUUID();
        appendInternalAccountLogin(accountA, "SUCCESS");
        appendInternalAccountLogin(accountA, "SUCCESS");
        appendInternalAccountLogin(accountB, "SUCCESS");
        appendInternalAccountLogin(accountA, "FAILURE"); // 失败登录不进入“最近登录”
        appendEvent("IDENTITY", "STAFF", accountA);      // 非登录动作不进入历史

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("businessDomain", "IDENTITY")
                        .param("objectType", "internal_account")
                        .param("objectId", accountA.toString())
                        .param("action", "LOGIN_SUCCEEDED")
                        .param("result", "SUCCESS")
                        .param("offset", "0")
                        .param("limit", "4")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].objectId").value(accountA.toString()));
    }

    @Test
    void list_loginHistory_doesNotReturnOtherAccountEvents() throws Exception {
        UUID accountA = UUID.randomUUID();
        UUID accountB = UUID.randomUUID();
        appendInternalAccountLogin(accountA, "SUCCESS");
        appendInternalAccountLogin(accountB, "SUCCESS");

        mockMvc.perform(get("/api/v1/audit-events")
                        .param("businessDomain", "IDENTITY")
                        .param("objectType", "internal_account")
                        .param("objectId", accountB.toString())
                        .param("action", "LOGIN_SUCCEEDED")
                        .param("result", "SUCCESS")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].objectId").value(accountB.toString()));
    }

    // ==================== Helpers ====================

    /** P016-B02-C02：内部账号登录事件（IDENTITY 域，objectType=internal_account）。 */
    private UUID appendInternalAccountLogin(UUID accountId, String result) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,actor_id,action,object_type,object_id,result,correlation_id,event_hash,created_at)"
                        + " VALUES(?,?,?,'IDENTITY',NOW(),'STAFF',?,'LOGIN_SUCCEEDED','internal_account',?,?,?,?,NOW())",
                id, TENANT_A, COMMUNITY_A, accountId, accountId, result, "login-correlation",
                String.format("%064x", new java.math.BigInteger(id.toString().replace("-", ""), 16)));
        return id;
    }

    private UUID appendEvent(String domain, String actorType, UUID actorId) {
        return appendEventForTenant(domain, actorType, actorId, TENANT_A, COMMUNITY_A);
    }

    private UUID appendEventWithContext(String domain, String actorType, UUID actorId, String contextJson) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,actor_id,action,object_type,object_id,result,correlation_id,context,event_hash,created_at)"
                        + " VALUES(?,?,?,?,NOW(),?,?,?,?,?,?,?,?::jsonb,?,NOW())",
                id, TENANT_A, COMMUNITY_A, domain, actorType, actorId,
                "TEST_ACTION", "test_object", UUID.randomUUID(), "SUCCESS", "test-correlation",
                contextJson,
                String.format("%064x", new java.math.BigInteger(id.toString().replace("-", ""), 16)));
        return id;
    }

    private UUID appendEventForTenant(String domain, String actorType, UUID actorId,
                                       UUID tenantId, UUID communityId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,actor_id,action,object_type,object_id,result,correlation_id,event_hash,created_at)"
                        + " VALUES(?,?,?,?,NOW(),?,?,?,?,?,?,?,?,NOW())",
                id, tenantId, communityId, domain, actorType, actorId,
                "TEST_ACTION", "test_object", UUID.randomUUID(), "SUCCESS", "test-correlation",
                String.format("%064x", new java.math.BigInteger(id.toString().replace("-", ""), 16)));
        return id;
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
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_ID));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }
}
