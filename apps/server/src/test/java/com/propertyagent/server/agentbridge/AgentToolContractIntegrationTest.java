package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEST-CON-005：Agent 工具契约与人工专属负向测试。
 *
 * 六个允许的 workorder agent 工具与 OpenAPI 契约一致；
 * 人工专属动作（接单、拒单、完工、验收、确认重开、缴费等）不存在 Agent 工具端点。
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class AgentToolContractIntegrationTest {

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
    private ToolWhitelist toolWhitelist;

    // ==================== M4 工具（原有 4 个） ====================

    @Test
    void m4Tools_queryContext_registered() {
        assertTrue(toolWhitelist.isRegistered("query-context"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("query-context").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertFalse(spec.writable());
    }

    @Test
    void p018Tools_knowledgeSearchRetired() {
        assertFalse(toolWhitelist.isRegistered("knowledge-search"), "旧 knowledge-search 已下线");
    }

    @Test
    void p018Tools_wikiIndexRegisteredForWikiAgents() {
        assertTrue(toolWhitelist.isRegistered("wiki-index"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("wiki-index").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertFalse(spec.writable());
        assertEquals(Set.of("CUSTOMER_SERVICE", "WORK_ORDER", "COLLECTION"), spec.allowedAgentTypes());
    }

    @Test
    void p018Tools_wikiReadPagesRegisteredForWikiAgents() {
        assertTrue(toolWhitelist.isRegistered("wiki-read-pages"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("wiki-read-pages").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertFalse(spec.writable());
        assertEquals(Set.of("CUSTOMER_SERVICE", "WORK_ORDER", "COLLECTION"), spec.allowedAgentTypes());
    }

    @Test
    void m4Tools_replyMessage_registered() {
        assertTrue(toolWhitelist.isRegistered("reply-message"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("reply-message").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
    }

    @Test
    void m4Tools_createWorkItem_registered() {
        assertTrue(toolWhitelist.isRegistered("create-work-item"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("create-work-item").orElseThrow();
        assertEquals("L3", spec.riskLevel());
        assertTrue(spec.writable());
    }

    // ==================== M5 工具（新增 4 个） ====================

    @Test
    void m5Tools_queryWorkOrderContext_registered() {
        assertTrue(toolWhitelist.isRegistered("query-work-order-context"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("query-work-order-context").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertFalse(spec.writable());
    }

    @Test
    void m5Tools_classifyWorkOrder_registered() {
        assertTrue(toolWhitelist.isRegistered("classify-work-order"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("classify-work-order").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
    }

    @Test
    void m5Tools_autoAssignWorkOrder_registered() {
        assertTrue(toolWhitelist.isRegistered("auto-assign-work-order"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("auto-assign-work-order").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
    }

    @Test
    void m5Tools_requestApproval_registered() {
        assertTrue(toolWhitelist.isRegistered("request-approval"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("request-approval").orElseThrow();
        assertEquals("L2", spec.riskLevel());
        assertTrue(spec.writable());
    }

    // ==================== M7 工具（新增 4 个） ====================

    @Test
    void m7Tools_handoffCollection_registeredForCustomerServiceOnly() {
        assertTrue(toolWhitelist.isRegistered("handoff-collection"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("handoff-collection").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
        assertEquals(Set.of("CUSTOMER_SERVICE"), spec.allowedAgentTypes());
    }

    @Test
    void m7Tools_recordPaymentPromise_registered() {
        assertTrue(toolWhitelist.isRegistered("record-payment-promise"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("record-payment-promise").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
        assertTrue(spec.allowedAgentTypes().contains("COLLECTION"));
    }

    @Test
    void m7Tools_pauseCollectionDispute_registered() {
        assertTrue(toolWhitelist.isRegistered("pause-collection-dispute"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("pause-collection-dispute").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
        assertTrue(spec.allowedAgentTypes().contains("COLLECTION"));
    }

    @Test
    void m7Tools_suggestCollectionRecovery_registered() {
        assertTrue(toolWhitelist.isRegistered("suggest-collection-recovery"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("suggest-collection-recovery").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
        assertTrue(spec.allowedAgentTypes().contains("COLLECTION"));
    }

    @Test
    void m7Tools_sendReminder_registered() {
        assertTrue(toolWhitelist.isRegistered("send-reminder"));
        ToolWhitelist.ToolSpec spec = toolWhitelist.get("send-reminder").orElseThrow();
        assertEquals("L1", spec.riskLevel());
        assertTrue(spec.writable());
        assertTrue(spec.allowedAgentTypes().contains("COLLECTION"));
    }

    // ==================== 工具总数验证 ====================

    @Test
    void totalRegisteredTools_is15() {
        Set<String> allTools = toolWhitelist.getAllToolNames();
        // P018：旧 knowledge-search 下线，新增 wiki-index / wiki-read-pages。
        assertEquals(15, allTools.size(), "应注册 15 个工具（3 M4 + 2 P018 + 5 M5 + 5 M7）");
    }

    // ==================== 人工专属动作不存在 Agent 工具端点 ====================

    @Test
    void humanOnly_acceptWorkOrder_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("accept-work-order"),
                "接单（accept-work-order）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_rejectAssignment_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("reject-assignment"),
                "拒单（reject-assignment）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_completeWorkOrder_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("complete-work-order"),
                "完工（complete-work-order）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_inspectWorkOrder_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("inspect-work-order"),
                "验收（inspect-work-order）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_confirmReopen_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("confirm-reopen"),
                "确认重开（confirm-reopen）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_registerPayment_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("register-payment"),
                "缴费（register-payment）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_generateBills_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("generate-bills"),
                "生成账单（generate-bills）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_cancelWorkOrder_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("cancel-work-order"),
                "取消工单（cancel-work-order）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_rejectWorkOrder_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("reject-work-order"),
                "驳回工单（reject-work-order）应为人工专属，无 Agent 工具端点");
    }

    @Test
    void humanOnly_ownerFeedback_noAgentTool() {
        assertFalse(toolWhitelist.isRegistered("submit-feedback"),
                "业主反馈（submit-feedback）应为人工专属，无 Agent 工具端点");
    }
}
