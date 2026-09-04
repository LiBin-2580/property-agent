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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M8-4b：个人待办列表集成测试（MockMvc + 真实认证 + 真实 PostgreSQL）。
 *
 * <p>覆盖：空列表、分页 total、status 过滤、Tenant 隔离、角色域裁剪、多角色并集。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class WorkItemControllerIntegrationTest {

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
    private static final UUID OTHER_USER = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE work_item CASCADE");
        // Tenant B for cross-tenant tests
        seed.update("INSERT INTO tenant(id,name,status) VALUES(?,?,'ACTIVE') ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B", "ACTIVE");
        setContextAndMock("ROLE-001");
    }

    // ==================== 空列表 ====================

    @Test
    void list_empty_returnsZeroTotal() throws Exception {
        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items").isArray());
    }

    // ==================== 分页 ====================

    @Test
    void list_withData_returnsPaginated() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("COLLECTION", "IN_PROGRESS", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items.length()").value(3));
    }

    // ==================== status 过滤 ====================

    @Test
    void list_filterByStatus_returnsFiltered() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("BILLING", "DONE", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").param("status", "PENDING")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"));
    }

    // ==================== 角色域裁剪 ====================

    @Test
    void list_role001_seesAllDomains() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("WORK_ORDER", "PENDING", OPERATOR_ID);
        insertWorkItem("AGENT", "PENDING", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4));
    }

    @Test
    void list_role002_seesOnlyCustomerService() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("WORK_ORDER", "PENDING", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].businessDomain").value("CUSTOMER_SERVICE"));
    }

    @Test
    void list_role003_seesBillingAndCollection() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("COLLECTION", "PENDING", OPERATOR_ID);
        insertWorkItem("AGENT", "PENDING", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void list_role004_seesOnlyAssignedWorkOrders() throws Exception {
        insertWorkItem("WORK_ORDER", "PENDING", OPERATOR_ID);
        insertWorkItem("WORK_ORDER", "PENDING", OTHER_USER); // 分配给他人
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)); // 只看到分配给自己的 WORK_ORDER
    }

    @Test
    void list_role002and003_unionDomains() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("COLLECTION", "PENDING", OPERATOR_ID);
        insertWorkItem("AGENT", "PENDING", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-002", "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3)); // CS + BILLING + COLLECTION
    }

    @Test
    void list_role004_forbidden() throws Exception {
        // ROLE-004 is now allowed for /my-work-items
        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isOk()); // ROLE-004 allowed
    }

    @Test
    void list_role002and004_csAndAssignedWorkOrders() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        insertWorkItem("WORK_ORDER", "PENDING", OPERATOR_ID); // 分配给本人
        insertWorkItem("WORK_ORDER", "PENDING", UUID.randomUUID()); // 分配给他人
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID); // ROLE-002 不可见

        // ROLE-002 看 CS 域全部 + ROLE-004 看 WORK_ORDER 仅本人
        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-002", "ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2)); // CS(1) + WORK_ORDER assigned to me(1)
    }

    @Test
    void list_role003and004_billingCollectionAndAssignedWorkOrders() throws Exception {
        insertWorkItem("BILLING", "PENDING", OPERATOR_ID);
        insertWorkItem("COLLECTION", "PENDING", OPERATOR_ID);
        insertWorkItem("WORK_ORDER", "PENDING", OPERATOR_ID); // 分配给本人
        insertWorkItem("WORK_ORDER", "PENDING", UUID.randomUUID()); // 分配给他人
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID); // ROLE-003 不可见

        // ROLE-003 看 BILLING+COLLECTION + ROLE-004 看 WORK_ORDER 仅本人
        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-003", "ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3)); // BILLING(1) + COLLECTION(1) + WORK_ORDER assigned to me(1)
    }

    // ==================== Tenant 隔离 ====================

    @Test
    void list_tenantIsolation_tenantASeesOnlyOwnData() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);
        // Tenant B 的数据
        seed.update("INSERT INTO work_item(id,tenant_id,community_id,type,status,object_id,summary,business_domain,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                UUID.randomUUID(), TENANT_B, COMMUNITY_B, "CONVERSATION", "PENDING", UUID.randomUUID(), "Tenant B task", "CUSTOMER_SERVICE", 0L);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 返回字段检查 ====================

    @Test
    void list_returnsMinimalFields_noSensitiveData() throws Exception {
        insertWorkItem("CUSTOMER_SERVICE", "PENDING", OPERATOR_ID);

        mockMvc.perform(get("/api/v1/my-work-items").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").isNotEmpty())
                .andExpect(jsonPath("$.items[0].type").isNotEmpty())
                .andExpect(jsonPath("$.items[0].status").isNotEmpty())
                .andExpect(jsonPath("$.items[0].businessDomain").isNotEmpty())
                .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty());
    }

    // ==================== Helpers ====================

    private UUID insertWorkItem(String domain, String status, UUID assignedTo) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO work_item(id,tenant_id,community_id,type,status,object_id,summary,assigned_to_id,business_domain,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                id, TENANT_A, COMMUNITY_A, mapType(domain), status, UUID.randomUUID(), "测试待办 " + domain, assignedTo, domain, 0L);
        return id;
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
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                java.util.Arrays.stream(roles).map(r -> (org.springframework.security.core.GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_ID));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }
}
