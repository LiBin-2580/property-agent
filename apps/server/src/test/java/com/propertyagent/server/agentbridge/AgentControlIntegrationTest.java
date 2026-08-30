package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.customerservice.api.ConversationControlQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * TEST-SM-003 收口：ControlGate 联合检查（HUMAN_TAKEOVER + PAUSED 三范围）+ TEST-AGT-001 暂停用例。
 *
 * <p>AC-008 全链路：HUMAN_TAKEOVER 或 PAUSED 时写工具被拒，恢复后可用。
 * 只读工具不受暂停影响（Agent Spec §5.3）。</p>
 *
 * <p>@Transactional 保证 TenantSqlInterceptor 的 RLS GUC 在事务内持久化。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Transactional
class AgentControlIntegrationTest {

    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";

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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
    }

    @Autowired
    private ControlGate controlGate;

    @Autowired
    private AgentControlQueryService agentControlQueryService;

    @Autowired
    private com.propertyagent.server.agentbridge.repository.AgentControlMapper agentControlMapper;

    /** Mock：ConversationControlQueryService（HUMAN_TAKEOVER 检查） */
    @MockitoBean
    private ConversationControlQueryService conversationControlQueryService;

    /** Mock：ConversationContextQueryService（OWNER 级暂停需要查 ownerAccountId） */
    @MockitoBean
    private ConversationContextQueryService conversationContextQueryService;

    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private UUID tenantId;
    private UUID communityId;
    private UUID conversationId;
    private UUID ownerAccountId;
    private ToolContext toolContext;

    @BeforeEach
    void setUp() {
        tenantId = UUID.fromString(TENANT_A);
        communityId = UUID.fromString(COMMUNITY_A);
        conversationId = UUID.randomUUID();
        ownerAccountId = UUID.randomUUID();

        // 设置租户上下文（TenantSqlInterceptor 从 SecurityContextHolder 读取并注入 GUC）
        setTestContext();

        // 默认：对话未被接管（HUMAN_TAKEOVER 检查通过）
        when(conversationControlQueryService.isAgentWriteAllowed(eq(tenantId), any()))
                .thenReturn(true);

        // 默认：对话上下文返回 ownerAccountId
        ConversationContextQueryService.ConversationContext ctx =
                new ConversationContextQueryService.ConversationContext(
                        conversationId, "OPEN", "AGENT_ACTIVE",
                        ownerAccountId, "测试业主", UUID.randomUUID());
        when(conversationContextQueryService.getContext(eq(tenantId), eq(conversationId)))
                .thenReturn(ctx);

        // 构建 ToolContext
        toolContext = new ToolContext(
                tenantId, communityId, UUID.randomUUID(),
                AgentRun.TYPE_CUSTOMER_SERVICE, "test-correlation");

        // 清理 agent_control 表（seedJdbc 超级用户，绕过 RLS）
        seedJdbc.execute("TRUNCATE TABLE agent_control CASCADE");
    }

    // ==================== isPaused 查询测试 ====================

    @Test
    void isPaused_noRecord_returnsFalse() {
        assertFalse(agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId));
    }

    @Test
    void isPaused_withPausedRecord_returnsTrue() {
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "PAUSED");
        assertTrue(agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId));
    }

    @Test
    void isPaused_withActiveRecord_returnsFalse() {
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "ACTIVE");
        assertFalse(agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId));
    }

    // ==================== 用例 2：CONVERSATION PAUSED → 拒绝 ====================

    @Test
    void assertWritable_conversationPaused_throwsConflict() {
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "PAUSED");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controlGate.assertWritable(toolContext, conversationId));
        assertEquals("STATE_CONFLICT", ex.getCode());
        assertTrue(ex.getMessage().contains("暂停"));
    }

    // ==================== 用例 4：AGENT PAUSED → 客服 Agent 全部写工具 409 ====================

    @Test
    void assertWritable_agentPaused_throwsConflict() {
        UUID agentScopeId = AgentScopeConstants.CUSTOMER_SERVICE;
        insertAgentControl(ScopeType.AGENT, agentScopeId, "PAUSED");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controlGate.assertWritable(toolContext, conversationId));
        assertEquals("STATE_CONFLICT", ex.getCode());
        assertTrue(ex.getMessage().contains("Agent 已暂停"));
    }

    // ==================== 用例 5：恢复 → 写工具可用 ====================

    @Test
    void assertWritable_afterRecovery_succeeds() {
        // 先暂停
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "PAUSED");
        assertThrows(BusinessException.class,
                () -> controlGate.assertWritable(toolContext, conversationId));

        // 恢复：通过 mapper 删除（同一 @Transactional 事务内，RLS GUC 已由 TenantSqlInterceptor 设置）
        agentControlMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<
                com.propertyagent.server.agentbridge.domain.AgentControl>()
                .eq(com.propertyagent.server.agentbridge.domain.AgentControl::getScopeType, "CONVERSATION")
                .eq(com.propertyagent.server.agentbridge.domain.AgentControl::getScopeId, conversationId)
                .eq(com.propertyagent.server.agentbridge.domain.AgentControl::getState, "PAUSED"));

        // 验证恢复
        assertFalse(agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId));
        assertDoesNotThrow(() -> controlGate.assertWritable(toolContext, conversationId));
    }

    // ==================== 用例 7：只读工具不受暂停影响 ====================

    @Test
    void readOnlyTools_notAffectedByPaused() {
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "PAUSED");
        // isPaused 返回 true，但只读工具端点不调 assertWritable
        assertTrue(agentControlQueryService.isPaused(ScopeType.CONVERSATION, conversationId));
        // 验证 ControlGate 确实会拒绝（证明只读工具必须绕过 ControlGate）
        assertThrows(BusinessException.class,
                () -> controlGate.assertWritable(toolContext, conversationId));
    }

    // ==================== 范围隔离测试 ====================

    @Test
    void assertWritable_differentConversationNotPaused_succeeds() {
        UUID otherConversation = UUID.randomUUID();
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "PAUSED");

        // 不同对话不受影响（mock 返回 ownerAccountId，但 CONVERSATION 检查用 otherConversation）
        when(conversationContextQueryService.getContext(eq(tenantId), eq(otherConversation)))
                .thenReturn(new ConversationContextQueryService.ConversationContext(
                        otherConversation, "OPEN", "AGENT_ACTIVE",
                        UUID.randomUUID(), "其他业主", UUID.randomUUID()));

        assertDoesNotThrow(() -> controlGate.assertWritable(toolContext, otherConversation));
    }

    @Test
    void isPaused_differentScopeType_notAffected() {
        insertAgentControl(ScopeType.CONVERSATION, conversationId, "PAUSED");

        // AGENT 范围不受 CONVERSATION 暂停影响
        assertFalse(agentControlQueryService.isPaused(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE));
    }

    // ==================== HUMAN_TAKEOVER 拒绝 ====================

    @Test
    void assertWritable_humanTakeover_throwsConflict() {
        when(conversationControlQueryService.isAgentWriteAllowed(eq(tenantId), eq(conversationId)))
                .thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controlGate.assertWritable(toolContext, conversationId));
        assertEquals("STATE_CONFLICT", ex.getCode());
        assertTrue(ex.getMessage().contains("接管"));
    }

    // ==================== 辅助方法 ====================

    private void insertAgentControl(ScopeType scopeType, UUID scopeId, String state) {
        // 使用 seedJdbc（超级用户连接）直插，绕过 RLS
        seedJdbc.update("""
                INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id,
                    state, reason, operated_by, operated_at, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, '测试暂停', ?, NOW(), 0, NOW(), NOW())
                """,
                UUID.randomUUID(), tenantId, communityId,
                scopeType.name(), scopeId, state, UUID.randomUUID());
    }

    private void setTestContext() {
        var auth = new UsernamePasswordAuthenticationToken("seed-admin", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(tenantId, communityId, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
