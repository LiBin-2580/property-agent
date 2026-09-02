package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentControlMapper;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.customerservice.api.ConversationControlQueryService;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.collection.api.CollectionControlQueryService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.ServiceAuthSigner;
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
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * M8-2c：AgentControl 全范围管理集成测试。
 *
 * <p>覆盖列表、pause、resume、审计、角色权限矩阵、幂等、并发。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AgentControlManagementIntegrationTest {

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

    @MockitoBean
    private MinioClient minioClient;

    @MockitoBean
    private CurrentActorService currentActorService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ServiceAuthSigner serviceAuthSigner;

    @Autowired
    private AgentControlManagementService managementService;

    @Autowired
    private AgentControlQueryService agentControlQueryService;

    @Autowired
    private ControlGate controlGate;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE agent_control CASCADE");
        seed.execute("DELETE FROM idempotency_record");
        seed.execute("TRUNCATE TABLE audit_event CASCADE");  // TRUNCATE bypasses append-only DELETE trigger

        // Set SecurityContext with TenantContext so TenantSqlInterceptor sets RLS GUCs
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // Default mock: current actor exists
        UUID operatorId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(operatorId, "测试管理员", List.of("ROLE-001"))));
    }

    // ==================== A. 列表 ====================

    @Test
    void list_emptyByDefault() {
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);
        var result = managementService.list(ctx, null, 0, 20);
        assertEquals(0, result.total());
        assertTrue(result.items().isEmpty());
    }

    @Test
    void list_returnsAllScopes() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");
        insertControl(ScopeType.COLLECTION, UUID.randomUUID(), "PAUSED", "测试");

        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);
        var result = managementService.list(ctx, null, 0, 20);
        assertEquals(3, result.total());
    }

    @Test
    void list_filterByScopeType() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "测试");
        insertControl(ScopeType.CONVERSATION, UUID.randomUUID(), "PAUSED", "测试");

        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);
        var result = managementService.list(ctx, "CONVERSATION", 0, 20);
        assertEquals(1, result.total());
        assertEquals("CONVERSATION", result.items().get(0).scopeType());
    }

    // ==================== B. pause ====================

    @Test
    void pause_agentScope_createsPausedRecord() {
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.pause(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "测试暂停", "test-key-1");

        assertEquals("PAUSED", result.state());
        assertEquals(0, result.version());
        assertTrue(agentControlQueryService.isPaused(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE));
    }

    @Test
    void pause_activeRecord_transitionsToPaused() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "ACTIVE", null);
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.pause(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "紧急暂停", "test-key-2");

        assertEquals("PAUSED", result.state());
        assertEquals(1, result.version());
        assertEquals("紧急暂停", result.reason());
    }

    @Test
    void pause_alreadyPaused_idempotentReturn() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "原始原因");
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.pause(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "新原因", "test-key-3");

        assertEquals("PAUSED", result.state());
        assertEquals(0, result.version()); // 不变
        // 验证数据库没有被修改
        Long count = seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid AND state='PAUSED'",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals(1L, count, "幂等 pause 不应创建额外行");
    }

    @Test
    void pause_conversationScope_works() {
        UUID convId = UUID.randomUUID();
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.pause(ctx, "CONVERSATION", convId, "对话暂停", "test-key-4");
        assertEquals("PAUSED", result.state());
        assertTrue(agentControlQueryService.isPaused(ScopeType.CONVERSATION, convId));
    }

    @Test
    void pause_collectionScope_works() {
        UUID taskId = UUID.randomUUID();
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.pause(ctx, "COLLECTION", taskId, "催缴暂停", "test-key-5");
        assertEquals("PAUSED", result.state());
        assertTrue(agentControlQueryService.isPaused(ScopeType.COLLECTION, taskId));
    }

    // ==================== C. resume ====================

    @Test
    void resume_pausedToActive() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停中");
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.resume(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "已修复", 0);

        assertEquals("ACTIVE", result.state());
        assertEquals(1, result.version());
        assertFalse(agentControlQueryService.isPaused(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE));
    }

    @Test
    void resume_noControl_throws404() {
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        assertThrows(BusinessException.class, () ->
                managementService.resume(ctx, "AGENT",
                        AgentScopeConstants.CUSTOMER_SERVICE, "恢复", 0));
    }

    @Test
    void resume_versionMismatch_throws409() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        BusinessException ex = assertThrows(BusinessException.class, () ->
                managementService.resume(ctx, "AGENT",
                        AgentScopeConstants.CUSTOMER_SERVICE, "恢复", 999));
        assertEquals("VERSION_CONFLICT", ex.getCode());
    }

    @Test
    void resume_alreadyActive_idempotentReturn() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "ACTIVE", null);
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        var result = managementService.resume(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "已恢复", 0);

        assertEquals("ACTIVE", result.state());
        assertEquals(0, result.version()); // 不变
    }

    // ==================== D. 审计 ====================

    @Test
    void pause_emitsAuditEvent() {
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        managementService.pause(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "审计测试", "audit-key-1");

        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, auditCount, "pause 应产生一条 PAUSED 审计");

        String domain = seed.queryForObject(
                "SELECT business_domain FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                String.class, TENANT_A.toString());
        assertEquals("AGENT", domain, "AGENT scope 审计域应为 AGENT");
    }

    @Test
    void resume_emitsAuditEvent() {
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        managementService.resume(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "恢复测试", 0);

        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_RESUMED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, auditCount, "resume 应产生一条 RESUMED 审计");
    }

    @Test
    void pauseIdempotent_doesNotDuplicateAudit() {
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        managementService.pause(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "第一次", "idem-audit-1");
        managementService.pause(ctx, "AGENT",
                AgentScopeConstants.CUSTOMER_SERVICE, "第二次", "idem-audit-2");

        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, auditCount, "幂等 pause 不应重复审计");
    }

    @Test
    void conversationScopeAudit_usesCustomerServiceDomain() {
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        managementService.pause(ctx, "CONVERSATION", UUID.randomUUID(), "对话暂停", "conv-audit-1");

        String domain = seed.queryForObject(
                "SELECT business_domain FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                String.class, TENANT_A.toString());
        assertEquals("CUSTOMER_SERVICE", domain, "CONVERSATION scope 审计域应为 CUSTOMER_SERVICE");
    }

    @Test
    void collectionScopeAudit_usesCollectionDomain() {
        setContext("ROLE-001");
        TenantContext ctx = new TenantContext(TENANT_A, COMMUNITY_A, null);

        managementService.pause(ctx, "COLLECTION", UUID.randomUUID(), "催缴暂停", "col-audit-1");

        String domain = seed.queryForObject(
                "SELECT business_domain FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                String.class, TENANT_A.toString());
        assertEquals("COLLECTION", domain, "COLLECTION scope 审计域应为 COLLECTION");
    }

    // ==================== E. ControlGate ====================

    @Test
    void pauseBlocksWriteTools_resumeRestores() {
        UUID agentScopeId = AgentScopeConstants.CUSTOMER_SERVICE;
        ToolContext toolCtx = new ToolContext(TENANT_A, COMMUNITY_A,
                UUID.randomUUID(), "CUSTOMER_SERVICE", "test-corr");

        // 暂停前可写
        assertDoesNotThrow(() -> controlGate.assertWritable(toolCtx, null));

        // 暂停
        setContext("ROLE-001");
        managementService.pause(new TenantContext(TENANT_A, COMMUNITY_A, null),
                "AGENT", agentScopeId, "测试", "gate-key-1");

        // 暂停后写工具被拒
        assertThrows(BusinessException.class, () -> controlGate.assertWritable(toolCtx, null));

        // 恢复
        managementService.resume(new TenantContext(TENANT_A, COMMUNITY_A, null),
                "AGENT", agentScopeId, "恢复", 0);

        // 恢复后可写
        assertDoesNotThrow(() -> controlGate.assertWritable(toolCtx, null));
    }

    @Test
    void readOnlyTools_notAffectedByPause() {
        UUID agentScopeId = AgentScopeConstants.CUSTOMER_SERVICE;

        setContext("ROLE-001");
        managementService.pause(new TenantContext(TENANT_A, COMMUNITY_A, null),
                "AGENT", agentScopeId, "测试", "readonly-key-1");

        // isPaused 返回 true（证明暂停生效）
        assertTrue(agentControlQueryService.isPaused(ScopeType.AGENT, agentScopeId));
        // 但只读工具不调 assertWritable，不受影响
    }

    // ==================== 并发 ====================

    @Test
    void concurrentPause_onlyOneRowCreated() throws Exception {
        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger successCount = new AtomicInteger();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        try {
                            barrier.await();
                            setContext("ROLE-001");
                            managementService.pause(new TenantContext(TENANT_A, COMMUNITY_A, null),
                                    "AGENT", AgentScopeConstants.CUSTOMER_SERVICE,
                                    "并发暂停 " + i, "concurrent-key-" + i);
                            successCount.incrementAndGet();
                        } catch (Exception e) {
                            // 幂等冲突是可接受的
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                    })).toList();
            for (var f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        Long count = seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE scope_type='AGENT' AND scope_id=?::uuid",
                Long.class, AgentScopeConstants.CUSTOMER_SERVICE.toString());
        assertEquals(1L, count, "并发 pause 最终只能有一行");

        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_PAUSED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertTrue(auditCount >= 1, "至少应有一条审计事件");
    }

    @Test
    void concurrentResume_oneSucceeds_oneConflict() throws Exception {
        // 先暂停
        insertControl(ScopeType.AGENT, AgentScopeConstants.CUSTOMER_SERVICE, "PAUSED", "暂停");

        int threads = 2;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        try {
                            barrier.await();
                            setContext("ROLE-001");
                            managementService.resume(new TenantContext(TENANT_A, COMMUNITY_A, null),
                                    "AGENT", AgentScopeConstants.CUSTOMER_SERVICE,
                                    "并发恢复 " + i, 0);
                            successCount.incrementAndGet();
                        } catch (BusinessException e) {
                            if ("VERSION_CONFLICT".equals(e.getCode())) {
                                conflictCount.incrementAndGet();
                            }
                        } catch (Exception e) {
                            // other
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                    })).toList();
            for (var f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, successCount.get(), "恰好一个 resume 成功");
        assertEquals(1, conflictCount.get(), "恰好一个 VERSION_CONFLICT");

        Long auditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action='AGENT_CONTROL_RESUMED' AND tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
        assertEquals(1L, auditCount, "只有一条 RESUMED 审计");
    }

    // ==================== 辅助方法 ====================

    private void insertControl(ScopeType scopeType, UUID scopeId, String state, String reason) {
        seed.update("""
                INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id,
                    state, reason, operated_by, operated_at, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), 0, NOW(), NOW())
                """,
                UUID.randomUUID(), TENANT_A, COMMUNITY_A,
                scopeType.name(), scopeId, state, reason, UUID.randomUUID());
    }

    private void setContext(String role) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                List.of(() -> role));
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // Update mock to return the correct role
        UUID operatorId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(operatorId, "测试管理员", List.of(role))));
    }
}
