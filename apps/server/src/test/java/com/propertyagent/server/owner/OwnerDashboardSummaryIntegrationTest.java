package com.propertyagent.server.owner;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M8-6：业主首页摘要 API 集成测试。
 *
 * <p>覆盖：ROLE-005 可访问、内部角色不可访问、跨 Tenant 不泄漏、
 * 欠费状态统计、进行中工单状态求和、未读消息生命周期。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class OwnerDashboardSummaryIntegrationTest {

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

    @Autowired
    private JdbcTemplate applicationJdbc;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID OWNER_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID UNIT_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID BUILDING_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE bill CASCADE");
        seed.execute("TRUNCATE TABLE work_order CASCADE");
        seed.execute("TRUNCATE TABLE conversation CASCADE");
        seed.execute("TRUNCATE TABLE message CASCADE");
        seed.execute("TRUNCATE TABLE owner_contact_unit CASCADE");
        seed.execute("TRUNCATE TABLE property_owner_binding CASCADE");
        seed.execute("TRUNCATE TABLE property_unit CASCADE");
        seed.execute("TRUNCATE TABLE building CASCADE");
        seed.execute("TRUNCATE TABLE owner_account CASCADE");
        seed.execute("TRUNCATE TABLE owner_contact CASCADE");
        seed.execute("TRUNCATE TABLE tenant CASCADE");
        seed.execute("TRUNCATE TABLE community CASCADE");

        // Seed tenant and community
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_A, "Tenant A");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING", COMMUNITY_A, TENANT_A, "Community A");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING", COMMUNITY_B, TENANT_B, "Community B");

        // Seed building and unit for Tenant A
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING",
                BUILDING_ID, TENANT_A, COMMUNITY_A, "Building A", "BA01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                UNIT_ID, TENANT_A, COMMUNITY_A, BUILDING_ID, "A-101", 80.0, 0);

        // Seed owner contact and account
        UUID contactId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                contactId, TENANT_A, COMMUNITY_A, "Test Owner", "13800000001", 0);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                OWNER_ID, TENANT_A, COMMUNITY_A, contactId, "13800000001", "x", "ACTIVE", 0);

        // Seed owner-unit binding
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,NOW(),?) ON CONFLICT DO NOTHING",
                UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"), TENANT_A, COMMUNITY_A, UNIT_ID, OWNER_ID, true, 0);
    }

    // ==================== ROLE-005 可访问 ====================

    @Test
    void summary_role005_returnsOk() throws Exception {
        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outstandingBillCount").isNumber())
                .andExpect(jsonPath("$.activeWorkOrderCount").isNumber())
                .andExpect(jsonPath("$.unreadMessageCount").isNumber());
    }

    // ==================== 内部角色不可访问 ====================

    @Test
    void summary_role001_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedInternal("ROLE-001")))
                .andExpect(status().isForbidden());
    }

    // ==================== 欠费账单统计 ====================

    @Test
    void summary_outstandingBills_countedCorrectly() throws Exception {
        // CONFIRMED_UNPAID 且已到期 → 计入
        seedBill(UUID.randomUUID(), "CONFIRMED_UNPAID", LocalDate.now().minusDays(1), "PROPERTY_FEE");
        // PARTIALLY_PAID 且已到期 → 计入
        seedBill(UUID.randomUUID(), "PARTIALLY_PAID", LocalDate.now().minusDays(1), "WATER_FEE");
        // PAID → 不计入
        seedBill(UUID.randomUUID(), "PAID", LocalDate.now().minusDays(1), "ELECTRICITY_FEE");
        // CANCELLED → 不计入
        seedBill(UUID.randomUUID(), "CANCELLED", LocalDate.now().minusDays(1), "PARKING_FEE");

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outstandingBillCount").value(2));
    }

    @Test
    void summary_futureBills_notCountedAsOutstanding() throws Exception {
        // 已到期 CONFIRMED_UNPAID → 计入
        seedBill(UUID.randomUUID(), "CONFIRMED_UNPAID", LocalDate.now().minusDays(1), "PROPERTY_FEE");
        // 未来未到期 CONFIRMED_UNPAID → 不计入（不同 fee_type 避免唯一约束）
        seedBill(UUID.randomUUID(), "CONFIRMED_UNPAID", LocalDate.now().plusDays(30), "WATER_FEE");
        // 未来未到期 PARTIALLY_PAID → 不计入
        seedBill(UUID.randomUUID(), "PARTIALLY_PAID", LocalDate.now().plusDays(30), "ELECTRICITY_FEE");

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outstandingBillCount").value(1));
    }

    // ==================== 进行中工单统计 ====================

    @Test
    void summary_activeWorkOrders_countedCorrectly() throws Exception {
        seedWorkOrder(UUID.randomUUID(), "IN_PROGRESS");
        seedWorkOrder(UUID.randomUUID(), "PENDING_INFO");
        seedWorkOrder(UUID.randomUUID(), "PENDING_ASSIGNMENT");
        seedWorkOrder(UUID.randomUUID(), "PENDING_ACCEPTANCE");
        seedWorkOrder(UUID.randomUUID(), "PENDING_INSPECTION");
        // CLOSED → 不计入
        seedWorkOrder(UUID.randomUUID(), "CLOSED");
        // CANCELLED → 不计入
        seedWorkOrder(UUID.randomUUID(), "CANCELLED");

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeWorkOrderCount").value(5));
    }

    // ==================== 未读消息生命周期（真实 HTTP 流程） ====================

    @Test
    void summary_unreadMessages_staffSendThenOwnerRead() throws Exception {
        UUID convId = seedConversation(UUID.randomUUID());
        UUID staffId = UUID.randomUUID();
        when(currentActorService.currentInternalActor()).thenReturn(Optional.of(
                new CurrentActorService.InternalActor(staffId, "客服测试员", List.of("ROLE-002"))));

        // 初始：0 未读
        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadMessageCount").value(0));

        // Staff 发消息（真实 HTTP）→ 未读变 1
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/conversations/{id}/messages", convId)
                        .contentType("application/json")
                        .content("{\"content\":\"你好\",\"channel\":\"OWNER_WEB\"}")
                        .header("Idempotency-Key", "staff-msg-" + UUID.randomUUID())
                        .with(csrf())
                        .with(authenticatedInternal("ROLE-002", staffId)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadMessageCount").value(1));

        // Owner 查看对话详情（真实 HTTP）→ 未读清零
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/owner/conversations/{id}", convId)
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadMessageCount").value(0));
    }

    @Test
    void summary_unreadMessages_ownerSendDoesNotSetUnread() throws Exception {
        UUID convId = seedConversation(UUID.randomUUID());

        // Owner 发消息 → 不产生未读
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/owner/conversations/{id}/messages", convId)
                        .contentType("application/json")
                        .content("{\"content\":\"我的报修\"}")
                        .header("Idempotency-Key", "owner-msg-" + UUID.randomUUID())
                        .with(csrf())
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadMessageCount").value(0));
    }

    @Test
    void staleMarkAsRead_doesNotClearConcurrentUnreadMessage() {
        UUID conversationId = seedConversation(UUID.randomUUID());
        seed.update("UPDATE conversation SET has_unread_for_owner=true, version=1 WHERE id=?", conversationId);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            applicationJdbc.queryForObject(
                    "SELECT set_config('app.tenant_id', ?, true)",
                    String.class, TENANT_A.toString());
            applicationJdbc.queryForObject(
                    "SELECT set_config('app.community_id', ?, true)",
                    String.class, COMMUNITY_A.toString());
            conversationRepository.markAsRead(TENANT_A, conversationId, 0L);
        });

        Boolean unread = seed.queryForObject(
                "SELECT has_unread_for_owner FROM conversation WHERE id=?", Boolean.class, conversationId);
        Long version = seed.queryForObject(
                "SELECT version FROM conversation WHERE id=?", Long.class, conversationId);
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.TRUE, unread);
        org.junit.jupiter.api.Assertions.assertEquals(1L, version);
    }

    // ==================== 跨 Tenant 不泄漏 ====================

    @Test
    void summary_crossTenant_notVisible() throws Exception {
        // Tenant A 的欠费账单
        seedBill(UUID.randomUUID(), "CONFIRMED_UNPAID", LocalDate.now().minusDays(1), "PROPERTY_FEE");

        // Tenant B 的欠费账单（不应计入）
        UUID unitB = UUID.randomUUID();
        UUID buildingB = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING",
                buildingB, TENANT_B, COMMUNITY_B, "Building B", "BB01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
                unitB, TENANT_B, COMMUNITY_B, buildingB, "B-101", 80.0, 0);
        seedBillForTenant(UUID.randomUUID(), "CONFIRMED_UNPAID", LocalDate.now().minusDays(1), "PROPERTY_FEE", TENANT_B, COMMUNITY_B, unitB);

        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outstandingBillCount").value(1));
    }

    // ==================== 无绑定房屋返回 0 ====================

    @Test
    void summary_noBindings_returnsZeros() throws Exception {
        UUID otherOwner = UUID.fromString("66666666-6666-6666-6666-666666666666");
        mockMvc.perform(get("/api/v1/owner/dashboard-summary")
                        .with(authenticatedOwner(otherOwner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outstandingBillCount").value(0))
                .andExpect(jsonPath("$.activeWorkOrderCount").value(0))
                .andExpect(jsonPath("$.unreadMessageCount").value(0));
    }

    // ==================== Helpers ====================

    private void seedBill(UUID id, String status, LocalDate dueDate, String feeType) {
        seedBillForTenant(id, status, dueDate, feeType, TENANT_A, COMMUNITY_A, UNIT_ID);
    }

    private void seedBillForTenant(UUID id, String status, LocalDate dueDate, String feeType,
                                    UUID tenantId, UUID communityId, UUID unitId) {
        String no = "BILL-" + id.toString().substring(0, 8);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,arrears_days,created_at,updated_at,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW(),NOW(),0)",
                id, tenantId, communityId, unitId, no, feeType, 1000.00, 0.00, 1000.00,
                dueDate.minusMonths(1), dueDate.minusDays(1), dueDate, status, 0);
    }

    private void seedWorkOrder(UUID id, String status) {
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone,status,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,0) ON CONFLICT DO NOTHING",
                id, TENANT_A, COMMUNITY_A, UNIT_ID, "WO-" + id.toString().substring(0, 8), "Test", "13800000001", status);
    }

    private UUID seedConversation(UUID id) {
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,NOW(),NOW()) ON CONFLICT DO NOTHING",
                id, TENANT_A, COMMUNITY_A, OWNER_ID, "OPEN", "AGENT_ACTIVE", 0);
        return id;
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedOwner(UUID ownerId) {
        var auth = new UsernamePasswordAuthenticationToken("owner-test", null,
                List.of((org.springframework.security.core.GrantedAuthority) () -> "ROLE-005"));
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, ownerId));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedInternal(String role) {
        return authenticatedInternal(role, UUID.randomUUID());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedInternal(
            String role, UUID operatorId) {
        var auth = new UsernamePasswordAuthenticationToken("internal-test", null,
                List.of((org.springframework.security.core.GrantedAuthority) () -> role));
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, operatorId));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }
}
