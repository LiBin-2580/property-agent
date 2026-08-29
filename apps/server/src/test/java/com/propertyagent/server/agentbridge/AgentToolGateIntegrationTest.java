package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEST-AGT-001：门禁管线 + 4 工具正反例 + TEST-CON-005 负向。
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Transactional
class AgentToolGateIntegrationTest {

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
        registry.add("app.seed.tenant-id", () -> "11111111-1111-1111-1111-111111111111");
        registry.add("app.seed.community-id", () -> "22222222-2222-2222-2222-222222222222");
    }

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private AgentRunContextResolver contextResolver;

    @Autowired
    private ToolWhitelist toolWhitelist;

    @Autowired
    private AgentRunRegistrationService agentRunRegistrationService;

    @Autowired
    private WorkItemService workItemService;

    @Autowired
    private WorkItemRepository workItemRepository;

    private UUID tenantId;
    private UUID communityId;
    private UUID agentRunId;

    @BeforeEach
    void setUp() {
        tenantId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        communityId = UUID.fromString("22222222-2222-2222-2222-222222222222");

        // 设置租户上下文（work_item 表有 RLS，TenantSqlInterceptor 从 SecurityContextHolder 注入 GUC）
        var auth = new UsernamePasswordAuthenticationToken("test-user", null,
                java.util.List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(tenantId, communityId, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // 注册一个 Agent Run
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                tenantId, communityId, AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1", java.util.Map.of("test", true),
                "test-registration-" + UUID.randomUUID(), "test-correlation-" + UUID.randomUUID());
        agentRunId = run.getAgentRunId();
    }

    // ==================== AgentRunContextResolver 测试 ====================

    @Test
    void resolve_withValidRun_returnsToolContext() {
        ToolContext ctx = contextResolver.resolve(agentRunId.toString());
        assertNotNull(ctx);
        assertEquals(tenantId, ctx.tenantId());
        assertEquals(communityId, ctx.communityId());
        assertEquals(agentRunId, ctx.agentRunId());
        assertEquals(AgentRun.TYPE_CUSTOMER_SERVICE, ctx.agentType());
    }

    @Test
    void resolve_withInvalidRunId_throwsNotFound() {
        assertThrows(BusinessException.class, () -> {
            contextResolver.resolve(UUID.randomUUID().toString());
        });
    }

    @Test
    void resolve_withInvalidFormat_throwsNotFound() {
        assertThrows(BusinessException.class, () -> {
            contextResolver.resolve("invalid-uuid");
        });
    }

    // ==================== ToolWhitelist 测试 ====================

    @Test
    void whitelist_queryContext_registered() {
        assertTrue(toolWhitelist.isRegistered("query-context"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("query-context").orElse(null);
        assertNotNull(spec);
        assertEquals("L1", spec.riskLevel());
        assertEquals(false, spec.writable());
    }

    @Test
    void whitelist_knowledgeSearch_registered() {
        assertTrue(toolWhitelist.isRegistered("knowledge-search"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("knowledge-search").orElse(null);
        assertNotNull(spec);
        assertEquals("L1", spec.riskLevel());
        assertEquals(false, spec.writable());
    }

    @Test
    void whitelist_replyMessage_registered() {
        assertTrue(toolWhitelist.isRegistered("reply-message"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("reply-message").orElse(null);
        assertNotNull(spec);
        assertEquals("L1", spec.riskLevel());
        assertEquals(true, spec.writable());
    }

    @Test
    void whitelist_createWorkItem_registered() {
        assertTrue(toolWhitelist.isRegistered("create-work-item"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("create-work-item").orElse(null);
        assertNotNull(spec);
        assertEquals("L3", spec.riskLevel());
        assertEquals(true, spec.writable());
    }

    // ==================== TEST-CON-005：人工专属负向 ====================

    @Test
    void whitelist_noRegisterPaymentTool() {
        assertEquals(false, toolWhitelist.isRegistered("register-payment"));
    }

    @Test
    void whitelist_noGenerateBillsTool() {
        assertEquals(false, toolWhitelist.isRegistered("generate-bills"));
    }

    @Test
    void whitelist_noConfirmBillsTool() {
        assertEquals(false, toolWhitelist.isRegistered("confirm-bills"));
    }

    // ==================== create-work-item 成功路径（假设 8，M4-3 补测） ====================

    @Test
    void createWorkItem_success_persistsWithPendingStatus() {
        UUID objectId = UUID.randomUUID();
        String summary = "业主报修需要现场检查";

        UUID workItemId = workItemService.createWorkItem(
                tenantId, communityId, "CONVERSATION", objectId, summary, null);

        assertNotNull(workItemId, "createWorkItem 必须返回非空 ID");

        // 验证落库
        WorkItem persisted = workItemRepository.findById(tenantId, workItemId).orElse(null);
        assertNotNull(persisted, "work_item 必须落库");
        assertEquals("CONVERSATION", persisted.getType(), "type 必须一致");
        assertEquals(WorkItem.STATUS_PENDING, persisted.getStatus(), "初始状态必须为 PENDING");
        assertEquals(objectId, persisted.getObjectId(), "objectId 必须一致");
        assertEquals(summary, persisted.getSummary(), "summary 必须一致");
    }

    @Test
    void createWorkItem_invalidType_throwsBadRequest() {
        assertThrows(BusinessException.class, () ->
                workItemService.createWorkItem(tenantId, communityId, "INVALID_TYPE",
                        UUID.randomUUID(), "test", null));
    }

    @Test
    void createWorkItem_blankSummary_throwsBadRequest() {
        assertThrows(BusinessException.class, () ->
                workItemService.createWorkItem(tenantId, communityId, "CONVERSATION",
                        UUID.randomUUID(), "", null));
    }
}
