package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEST-AGT-001：门禁管线 + 4 工具正反例 + TEST-CON-005 负向。
 */
@SpringBootTest
class AgentToolGateIntegrationTest {

    @Autowired
    private AgentRunContextResolver contextResolver;

    @Autowired
    private ToolWhitelist toolWhitelist;

    @Autowired
    private AgentRunRegistrationService agentRunRegistrationService;

    private UUID tenantId;
    private UUID communityId;
    private UUID agentRunId;

    @BeforeEach
    void setUp() {
        tenantId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        communityId = UUID.fromString("22222222-2222-2222-2222-222222222222");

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
}
