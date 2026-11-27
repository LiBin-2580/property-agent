package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.AgentScopeConstants;
import com.propertyagent.server.agentbridge.application.AuditTarget;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolPipeline;
import com.propertyagent.server.agentbridge.controller.AgentToolController;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M8-1b：ToolPipeline 审计闭环行为测试。
 *
 * <p>验证每次 ToolPipeline 调用最终最多写入一条 TOOL_CALL 审计事件，
 * 覆盖 SUCCESS、REJECTED、FAILURE。callId 使用 SHA-256 派生。</p>
 */
@SpringBootTest
@Testcontainers
class ToolPipelineAuditIntegrationTest {

    @Container
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("test")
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
        registry.add("app.seed.tenant-id", () -> TENANT_ID);
        registry.add("app.seed.community-id", () -> COMMUNITY_ID);
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OWNER_CONTACT_ID = UUID.fromString("aaaaaaaa-1000-0000-0000-000000000001");
    private static final UUID OWNER_ACCOUNT_ID = UUID.fromString("aaaaaaaa-2000-0000-0000-000000000001");

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private ToolPipeline toolPipeline;

    @Autowired
    private AuditEventRepository auditEventRepository;

    private JdbcTemplate seed;
    private UUID agentRunId;
    private ToolContext toolContext;
    private Authentication originalAuthentication;
    private TenantContext originalTenantContext;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        seed.execute("DELETE FROM agent_control");
        seed.execute("DELETE FROM idempotency_record");

        seed.update("""
                INSERT INTO owner_contact (
                    id, tenant_id, community_id, name, phone, version, created_at, updated_at
                ) VALUES (?, ?, ?, 'M8 Audit Owner', '13900008888', 0, NOW(), NOW())
                ON CONFLICT (id) DO NOTHING
                """, OWNER_CONTACT_ID, TENANT_ID, COMMUNITY_ID);
        seed.update("""
                INSERT INTO owner_account (
                    id, tenant_id, community_id, contact_id, phone,
                    password_hash, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, '13900008888', 'test-hash', 'ACTIVE', 0, NOW(), NOW())
                ON CONFLICT (id) DO NOTHING
                """, OWNER_ACCOUNT_ID, TENANT_ID, COMMUNITY_ID, OWNER_CONTACT_ID);

        TenantContext.clear();
        SecurityContextHolder.clearContext();

        var auth = new UsernamePasswordAuthenticationToken("test-user", null, List.of());
        originalTenantContext = new TenantContext(TENANT_ID, COMMUNITY_ID, UUID.randomUUID());
        auth.setDetails(originalTenantContext);
        originalAuthentication = auth;
        SecurityContextHolder.getContext().setAuthentication(originalAuthentication);

        // 创建 AgentRun 用于 ToolContext
        agentRunId = UUID.randomUUID();
        seed.execute("SELECT set_config('app.tenant_id', '" + TENANT_ID + "', true)");
        seed.execute("SELECT set_config('app.community_id', '" + COMMUNITY_ID + "', true)");
        seed.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type, status,
                    payload_version, payload, registration_key, attempts, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'CUSTOMER_SERVICE', 'RUNNING',
                    'agent-run-v1', '{}', ?, 0, NOW(), NOW())
                ON CONFLICT (id) DO NOTHING
                """, agentRunId, TENANT_ID, COMMUNITY_ID, UUID.randomUUID(),
                "test-reg-key-" + agentRunId);

        toolContext = new ToolContext(TENANT_ID, COMMUNITY_ID, agentRunId, "CUSTOMER_SERVICE", "test-corr");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        if (seed != null) {
            seed.execute("DELETE FROM agent_control");
        }
    }

    // ==================== success_writesOneSuccessAudit ====================

    @Test
    void success_writesOneSuccessAudit() {
        UUID conversationId = UUID.randomUUID();
        Object result = toolPipeline.run(toolContext, "query-context",
                new AgentToolController.AgentContextQueryRequest(conversationId),
                new AuditTarget("conversation", conversationId),
                () -> Map.of("result", "ok"));

        assertEquals(Map.of("result", "ok"), result);
        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, null, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(1, events.size(), "成功调用必须精确产生一条审计");
        AuditEvent event = events.get(0);
        assertEquals("TOOL_CALL", event.getAction());
        assertEquals(AuditEventService.RESULT_SUCCESS, event.getResult());
        assertEquals("conversation", event.getObjectType());
        assertEquals(conversationId, event.getObjectId());
    }

    // ==================== eachInvocation_writesAtMostOneAuditEvent ====================

    @Test
    void eachInvocation_writesAtMostOneAuditEvent() {
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            toolPipeline.run(toolContext, "query-context",
                    new AgentToolController.AgentContextQueryRequest(UUID.randomUUID()),
                    () -> Map.of("idx", idx));
            assertEquals(i + 1, listToolEvents().size(),
                    "每次成功调用必须且只能新增一条审计");
        }

        assertEquals(3, listToolEvents().size());
    }

    // ==================== validationFailure_writesOneRejectedAudit ====================

    @Test
    void validationFailure_writesOneRejectedAudit() {
        // reply-message 需要 conversationId 不为空，传 null 触发验证失败
        var request = new AgentToolController.AgentReplyRequest(
                null, // @NotNull conversationId → 验证失败
                "test", "ANSWER", null, null);

        assertThrows(Exception.class, () ->
                toolPipeline.run(toolContext, "reply-message", request,
                        "test-key-1", UUID.randomUUID(),
                        new AuditTarget("conversation", UUID.randomUUID()),
                        () -> Map.of("result", "ok")));

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, AuditEventService.DOMAIN_AGENT, null, null, "TOOL_CALL",
                null, null, AuditEventService.RESULT_REJECTED, null, null, 0, 100);
        assertEquals(1, events.size(), "验证失败应产生一条 REJECTED 审计");
        assertTrue(events.get(0).getReason() != null && events.get(0).getReason().contains("INVALID_TOOL_ARGUMENT"),
                "reason 应包含 INVALID_TOOL_ARGUMENT");
    }

    // ==================== businessException_writesOneRejectedAudit ====================

    @Test
    void businessException_writesOneRejectedAudit() {
        UUID conversationId = seedConversation("AGENT_ACTIVE");
        var request = new AgentToolController.AgentReplyRequest(
                conversationId, "test", "ANSWER", null, null);

        BusinessException thrown = assertThrows(BusinessException.class, () ->
                toolPipeline.run(toolContext, "reply-message", request,
                        "test-key-2", conversationId,
                        new AuditTarget("conversation", conversationId),
                        () -> { throw new BusinessException("STATE_CONFLICT",
                                org.springframework.http.HttpStatus.CONFLICT, "业务拒绝"); }));
        assertEquals("STATE_CONFLICT", thrown.getCode());

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, AuditEventService.DOMAIN_AGENT, null, null, "TOOL_CALL",
                null, null, AuditEventService.RESULT_REJECTED, null, null, 0, 100);
        assertEquals(1, events.size(), "BusinessException 应产生一条 REJECTED 审计");
        assertEquals("STATE_CONFLICT", events.get(0).getReason());
    }

    // ==================== executorFailure_writesOneFailureAudit ====================

    @Test
    void executorFailure_writesOneFailureAudit() {
        // 使用只读工具（跳过 ControlGate），executor 抛 RuntimeException → FAILURE
        var request = new AgentToolController.AgentContextQueryRequest(UUID.randomUUID());

        assertThrows(Exception.class, () ->
                toolPipeline.run(toolContext, "query-context", request,
                        new AuditTarget("knowledge_article", UUID.randomUUID()),
                        () -> { throw new RuntimeException(
                                "password=secret token=abc sql=SELECT path=C:\\private"); }));

        // 通过 seed JdbcTemplate 查询（不受 Spring 事务快照影响）
        long failureCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=? AND result='FAILURE'",
                Long.class, TENANT_ID);
        assertEquals(1, failureCount, "系统异常应产生一条 FAILURE 审计");
        AuditEvent event = listToolEvents().get(0);
        assertEquals("INTERNAL_ERROR", event.getReason());
        String serialized = String.join("|",
                String.valueOf(event.getReason()), String.valueOf(event.getContext()));
        assertFalse(serialized.contains("secret"));
        assertFalse(serialized.contains("SELECT"));
        assertFalse(serialized.contains("C:\\private"));
    }

    // ==================== auditContainsActualBusinessObjectId ====================

    @Test
    void auditContainsActualBusinessObjectId() {
        UUID conversationId = UUID.randomUUID();
        var request = new AgentToolController.AgentContextQueryRequest(conversationId);

        toolPipeline.run(toolContext, "query-context", request,
                new AuditTarget("conversation", conversationId),
                () -> Map.of("result", "ok"));

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, null, null, null, "TOOL_CALL", null, null, null, null, null, 0, 100);
        assertFalse(events.isEmpty(), "应有审计事件");
        AuditEvent event = events.get(0);
        assertEquals("conversation", event.getObjectType(),
                "objectType 应来自 AuditTarget");
        assertEquals(conversationId, event.getObjectId(),
                "objectId 应来自 AuditTarget 的真实业务 ID");
    }

    // ==================== callIdUsesSha256AndDoesNotExposeIdempotencyKey ====================

    @Test
    void callIdUsesSha256AndDoesNotExposeIdempotencyKey() {
        String idempotencyKey = "secret-idempotency-key-12345";
        UUID conversationId = seedConversation("AGENT_ACTIVE");
        var request = new AgentToolController.AgentReplyRequest(
                conversationId, "test content", "ANSWER", null, null);

        toolPipeline.run(toolContext, "reply-message", request,
                idempotencyKey, conversationId,
                new AuditTarget("conversation", conversationId),
                () -> Map.of("result", "ok"));

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, null, null, null, "TOOL_CALL", null, null, null, null, null, 0, 100);
        assertFalse(events.isEmpty(), "应有审计事件");
        AuditEvent event = events.get(0);

        // callId 应是 SHA-256 派生的 UUID（非 MD5 nameUUIDFromBytes）
        // 验证方式：用相同的输入重新计算 SHA-256 并比较
        String raw = agentRunId + ":reply-message:" + idempotencyKey;
        UUID expected = sha256Uuid(raw);
        assertEquals(expected, event.getId(),
                "callId 应使用 SHA-256 派生（非 MD5 nameUUIDFromBytes）");

        // 原始 Idempotency-Key 不得出现在任何字段中
        String context = event.getContext() != null ? event.getContext() : "";
        String reason = event.getReason() != null ? event.getReason() : "";
        assertFalse(context.contains(idempotencyKey), "context 不应包含原始 Idempotency-Key");
        assertFalse(reason.contains(idempotencyKey), "reason 不应包含原始 Idempotency-Key");
    }

    // ==================== pausedToolCall_writesOneRejectedAudit ====================

    @Test
    void pausedToolCall_writesOneRejectedAudit() {
        // 先删除可能存在的同 scope 记录，再插入 AGENT 级暂停
        seed.update("DELETE FROM agent_control WHERE tenant_id=? AND scope_type='AGENT' AND scope_id=?",
                TENANT_ID, AgentScopeConstants.CUSTOMER_SERVICE);
        seed.update("""
                INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id, state, reason, operated_by, operated_at)
                VALUES (?, ?, ?, 'AGENT', ?, 'PAUSED', '测试暂停', ?, NOW())
                """,
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID,
                AgentScopeConstants.CUSTOMER_SERVICE,
                UUID.randomUUID());

        var request = new AgentToolController.AgentReplyRequest(
                UUID.randomUUID(), "test", "ANSWER", null, null);

        assertThrows(BusinessException.class, () ->
                toolPipeline.run(toolContext, "reply-message", request,
                        "pause-key-1", UUID.randomUUID(),
                        new AuditTarget("conversation", UUID.randomUUID()),
                        () -> Map.of("result", "ok")));

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, AuditEventService.DOMAIN_AGENT, null, null, "TOOL_CALL",
                null, null, AuditEventService.RESULT_REJECTED, null, null, 0, 100);
        assertEquals(1, events.size(), "PAUSED 拒绝应产生一条 REJECTED 审计");
        assertEquals("AGENT_PAUSED", events.get(0).getReason());
    }

    // ==================== takeoverToolCall_writesOneRejectedAudit ====================

    @Test
    void takeoverToolCall_writesOneRejectedAudit() {
        UUID conversationId = seedConversation("HUMAN_TAKEOVER");

        var request = new AgentToolController.AgentReplyRequest(
                conversationId, "test", "ANSWER", null, null);

        assertThrows(BusinessException.class, () ->
                toolPipeline.run(toolContext, "reply-message", request,
                        "takeover-key-1", conversationId,
                        new AuditTarget("conversation", conversationId),
                        () -> Map.of("result", "ok")));

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, AuditEventService.DOMAIN_AGENT, null, null, "TOOL_CALL",
                null, null, AuditEventService.RESULT_REJECTED, null, null, 0, 100);
        assertEquals(1, events.size(), "HUMAN_TAKEOVER 拒绝应产生一条 REJECTED 审计");
    }

    @Test
    void missingIdempotencyKey_writesExactlyOneRejectedAudit() {
        UUID conversationId = UUID.randomUUID();
        var request = new AgentToolController.AgentReplyRequest(
                conversationId, "test", "ANSWER", null, null);

        BusinessException thrown = assertThrows(BusinessException.class, () ->
                toolPipeline.run(toolContext, "reply-message", request,
                        null, conversationId,
                        new AuditTarget("conversation", conversationId),
                        () -> Map.of("result", "unexpected")));

        assertEquals("INVALID_TOOL_ARGUMENT", thrown.getCode());
        List<AuditEvent> events = listToolEvents();
        assertEquals(1, events.size());
        assertEquals(AuditEventService.RESULT_REJECTED, events.get(0).getResult());
        assertEquals("MISSING_IDEMPOTENCY_KEY", events.get(0).getReason());
    }

    @Test
    void disallowedAgentType_writesExactlyOneRejectedAudit() {
        UUID workOrderId = UUID.randomUUID();

        BusinessException thrown = assertThrows(BusinessException.class, () ->
                toolPipeline.run(toolContext, "query-work-order-context",
                        new AgentToolController.WorkOrderContextQueryRequest(workOrderId),
                        new AuditTarget("work_order", workOrderId),
                        () -> Map.of("result", "unexpected")));

        assertEquals("FORBIDDEN", thrown.getCode());
        List<AuditEvent> events = listToolEvents();
        assertEquals(1, events.size());
        assertEquals("AGENT_TYPE_NOT_ALLOWED", events.get(0).getReason());
    }

    @Test
    void pausedRequestApproval_writesOneRejectedAudit() {
        ToolContext workOrderContext = new ToolContext(
                TENANT_ID, COMMUNITY_ID, agentRunId, "WORK_ORDER", "test-corr");
        seedAgentPause(AgentScopeConstants.WORK_ORDER);
        AtomicBoolean executed = new AtomicBoolean();
        UUID workOrderId = UUID.randomUUID();
        String idempotencyKey = "paused-request-approval";

        Object result = toolPipeline.runWithAgentPauseFallback(
                workOrderContext, "request-approval", new Object(), idempotencyKey,
                new AuditTarget("work_order", workOrderId),
                () -> Map.of("outcome", "NEEDS_HUMAN"),
                () -> {
                    executed.set(true);
                    return Map.of("outcome", "PENDING_APPROVAL");
                });

        assertEquals(Map.of("outcome", "NEEDS_HUMAN"), result);
        assertFalse(executed.get(), "暂停门禁必须发生在 executor 之前");
        List<AuditEvent> events = listToolEvents();
        assertEquals(1, events.size());
        assertEquals(AuditEventService.RESULT_REJECTED, events.get(0).getResult());
        assertEquals("AGENT_PAUSED", events.get(0).getReason());
        Long idempotencyRows = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Long.class, TENANT_ID, idempotencyKey);
        assertEquals(0L, idempotencyRows, "暂停结果不得进入幂等快照");
    }

    @Test
    void success_restoresOriginalSecurityAndTenantContext() {
        toolPipeline.run(toolContext, "query-context",
                new AgentToolController.AgentContextQueryRequest(UUID.randomUUID()),
                new AuditTarget("knowledge_article", UUID.randomUUID()),
                () -> Map.of("result", "ok"));

        assertOriginalContextRestored();
    }

    @Test
    void businessFailure_restoresOriginalSecurityAndTenantContext() {
        BusinessException original = new BusinessException(
                "STATE_CONFLICT", org.springframework.http.HttpStatus.CONFLICT, "业务拒绝");

        BusinessException thrown = assertThrows(BusinessException.class, () ->
                toolPipeline.run(toolContext, "query-context",
                        new AgentToolController.AgentContextQueryRequest(UUID.randomUUID()),
                        new AuditTarget("knowledge_article", UUID.randomUUID()),
                        () -> { throw original; }));

        assertSame(original, thrown);
        assertOriginalContextRestored();
    }

    @Test
    void systemFailure_restoresOriginalSecurityAndTenantContext() {
        RuntimeException original = new RuntimeException("system failure");

        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                toolPipeline.run(toolContext, "query-context",
                        new AgentToolController.AgentContextQueryRequest(UUID.randomUUID()),
                        new AuditTarget("knowledge_article", UUID.randomUUID()),
                        () -> { throw original; }));

        assertSame(original, thrown);
        assertOriginalContextRestored();
    }

    // ==================== 辅助方法 ====================

    private List<AuditEvent> listToolEvents() {
        return auditEventRepository.list(
                TENANT_ID, AuditEventService.DOMAIN_AGENT, null, null, "TOOL_CALL",
                null, null, null, null, null, 0, 100);
    }

    private UUID seedConversation(String controlState) {
        UUID conversationId = UUID.randomUUID();
        seed.update("""
                INSERT INTO conversation (
                    id, tenant_id, community_id, owner_account_id,
                    status, control_state, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'OPEN', ?, 0, NOW(), NOW())
                """, conversationId, TENANT_ID, COMMUNITY_ID, OWNER_ACCOUNT_ID, controlState);
        return conversationId;
    }

    private void seedAgentPause(UUID scopeId) {
        seed.update("""
                INSERT INTO agent_control (
                    id, tenant_id, community_id, scope_type, scope_id,
                    state, reason, operated_by, operated_at
                ) VALUES (?, ?, ?, 'AGENT', ?, 'PAUSED', 'M8-1b test', ?, NOW())
                """, UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, scopeId, UUID.randomUUID());
    }

    private void assertOriginalContextRestored() {
        assertSame(originalAuthentication,
                SecurityContextHolder.getContext().getAuthentication(),
                "ToolPipeline 必须恢复原 Authentication 实例");
        assertEquals(originalTenantContext, TenantContext.current(),
                "ToolPipeline 必须恢复原 TenantContext");

        // 清除 SecurityContext 后应看不到残留值，从而证明 ThreadLocal 没有泄漏。
        SecurityContextHolder.clearContext();
        assertNull(TenantContext.current(), "ToolPipeline 不得在线程中残留 TenantContext");
        SecurityContextHolder.getContext().setAuthentication(originalAuthentication);
    }

    private static UUID sha256Uuid(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] full = md.digest(input.getBytes(StandardCharsets.UTF_8));
            long msb = 0, lsb = 0;
            for (int i = 0; i < 8; i++) msb = (msb << 8) | (full[i] & 0xFF);
            for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (full[i] & 0xFF);
            return new UUID(msb, lsb);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
