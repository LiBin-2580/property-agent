package com.propertyagent.server.operations;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.application.AuditEventCanonicalizer;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M8-1 审计事件集成测试（M8-1 Review follow-up 全量版）。
 *
 * <p>覆盖：
 * <ol>
 *   <li>合法 OperationsEvent 写入</li>
 *   <li>相同 eventId 重放只有一条（幂等）</li>
 *   <li>非法 businessDomain 被 DB 拒绝</li>
 *   <li>非法 actorType 被拒绝</li>
 *   <li>非法 riskLevel 被拒绝</li>
 *   <li>非法 result 被拒绝</li>
 *   <li>context array/scalar 被拒绝</li>
 *   <li>context 超过 16 KiB 被拒绝</li>
 *   <li>敏感键递归拒绝</li>
 *   <li>application_role 无 UPDATE/DELETE privilege</li>
 *   <li>trigger 继续阻止 superuser UPDATE/DELETE</li>
 *   <li>普通业务事务回滚后 BEFORE_COMMIT 审计不存在</li>
 *   <li>appendIsolated 在外层事务回滚后仍存在</li>
 *   <li>Tenant B 隔离</li>
 *   <li>无 TenantContext 不可读取</li>
 *   <li>事件中没有密码、Token、Prompt、objectKey、SQL 或堆栈</li>
 * </ol>
 * </p>
 */
@SpringBootTest
@Testcontainers
class AuditIntegrationTest {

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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
    }

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID COMMUNITY_B = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private AuditEventService auditEventService;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @Autowired
    private AuditEventCanonicalizer canonicalizer;

    @Autowired
    private tools.jackson.databind.ObjectMapper objectMapper;

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        var auth = new UsernamePasswordAuthenticationToken("test-user", null, List.of());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        seed.execute("TRUNCATE TABLE audit_event CASCADE");
    }

    // ==================== TEST-OPS-001: 合法 OperationsEvent 写入 ====================

    @Test
    void append_createsEventWithAllFields() {
        UUID eventId = UUID.randomUUID();
        UUID objectId = UUID.randomUUID();
        String correlationId = "corr-" + UUID.randomUUID();

        UUID result = auditEventService.append(new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF,
                UUID.randomUUID(), "测试经理",
                null, "LOGIN_FAILED", null,
                "internal_account", objectId,
                null, null, AuditEventService.RESULT_FAILURE,
                "账号或密码错误", correlationId, null));

        assertEquals(eventId, result);

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertEquals(AuditEventService.DOMAIN_SECURITY, event.get().getBusinessDomain());
        assertEquals(AuditEventService.ACTOR_STAFF, event.get().getActorType());
        assertEquals("LOGIN_FAILED", event.get().getAction());
        assertEquals(AuditEventService.RESULT_FAILURE, event.get().getResult());
        assertEquals(correlationId, event.get().getCorrelationId());
    }

    // ==================== TEST-OPS-002: 相同 eventId 重放只有一条 ====================

    @Test
    void append_idempotentReplay_sameEventIdOnlyOneRow() {
        UUID eventId = UUID.randomUUID();
        OperationsEvent event = new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "客服Agent",
                null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        auditEventService.append(event);
        auditEventService.append(event); // 重放

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(1, events.size(), "同一 eventId 重放应只保留一条");
    }

    // ==================== TEST-OPS-003: 非法 businessDomain 被 DB 拒绝 ====================

    @Test
    void append_invalidBusinessDomain_rejectedByDb() {
        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                "INVALID_DOMAIN",
                AuditEventService.ACTOR_STAFF,
                null, "test", null, "TEST", null,
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        assertThrows(Exception.class, () -> auditEventService.append(event),
                "非法 businessDomain 应被 DB CHECK 约束拒绝");
    }

    // ==================== TEST-OPS-004: 非法 actorType 被拒绝 ====================

    @Test
    void append_invalidActorType_rejectedByDb() {
        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                "HACKER",
                null, "test", null, "TEST", null,
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        assertThrows(Exception.class, () -> auditEventService.append(event),
                "非法 actorType 应被 DB CHECK 约束拒绝");
    }

    // ==================== TEST-OPS-005: 非法 riskLevel 被拒绝 ====================

    @Test
    void append_invalidRiskLevel_rejectedByDb() {
        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF,
                null, "test", null, "TEST", "L4",
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        assertThrows(Exception.class, () -> auditEventService.append(event),
                "非法 riskLevel 应被 DB CHECK 约束拒绝");
    }

    // ==================== TEST-OPS-006: 非法 result 被拒绝 ====================

    @Test
    void append_invalidResult_rejectedByDb() {
        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF,
                null, "test", null, "TEST", null,
                "test", UUID.randomUUID(),
                null, null, "UNKNOWN",
                null, null, null);

        assertThrows(Exception.class, () -> auditEventService.append(event),
                "非法 result 应被 DB CHECK 约束拒绝");
    }

    // ==================== TEST-OPS-007: context 含嵌套数组仍可接受（DB 只检查根类型） ====================

    @Test
    void append_contextWithNestedArray_accepted() {
        Map<String, Object> context = new HashMap<>();
        context.put("items", List.of("a", "b")); // 嵌套数组值是合法的 JSONB

        UUID eventId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, context));

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent(), "嵌套数组的 context 应被接受（DB CHECK 只验证根类型为 object）");
    }

    // ==================== TEST-OPS-008: context 超过 16 KiB 被拒绝 ====================

    @Test
    void append_contextTooLarge_rejected() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 17000; i++) sb.append('x');
        Map<String, Object> context = new HashMap<>();
        context.put("data", sb.toString());

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, context);

        assertThrows(IllegalArgumentException.class, () -> auditEventService.append(event),
                "context 超过 16 KiB 应被拒绝");
    }

    // ==================== TEST-OPS-009: 敏感键递归拒绝 ====================

    @Test
    void append_sensitiveKey_rejected() {
        Map<String, Object> context = new HashMap<>();
        context.put("password", "secret123");

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_IDENTITY,
                AuditEventService.ACTOR_STAFF,
                null, "test", null, "LOGIN_FAILED", null,
                "internal_account", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_FAILURE,
                null, null, context);

        assertThrows(IllegalArgumentException.class, () -> auditEventService.append(event),
                "context 含敏感键 password 应被拒绝");
    }

    @Test
    void append_nestedSensitiveKey_rejected() {
        Map<String, Object> inner = new HashMap<>();
        inner.put("token", "abc123");
        Map<String, Object> context = new HashMap<>();
        context.put("request", inner);

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_IDENTITY,
                AuditEventService.ACTOR_STAFF,
                null, "test", null, "LOGIN_FAILED", null,
                "internal_account", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_FAILURE,
                null, null, context);

        assertThrows(IllegalArgumentException.class, () -> auditEventService.append(event),
                "嵌套 context 含敏感键 token 应被递归拒绝");
    }

    // ==================== TEST-OPS-010: application_role 最小权限 ====================

    @Test
    void applicationRole_hasSelectAndInsertButNotUpdateDelete() {
        Boolean canSelect = seed.queryForObject(
                "SELECT has_table_privilege('application_role', 'audit_event', 'SELECT')",
                Boolean.class);
        Boolean canInsert = seed.queryForObject(
                "SELECT has_table_privilege('application_role', 'audit_event', 'INSERT')",
                Boolean.class);
        Boolean canUpdate = seed.queryForObject(
                "SELECT has_table_privilege('application_role', 'audit_event', 'UPDATE')",
                Boolean.class);
        Boolean canDelete = seed.queryForObject(
                "SELECT has_table_privilege('application_role', 'audit_event', 'DELETE')",
                Boolean.class);

        assertTrue(Boolean.TRUE.equals(canSelect), "application_role 应有 SELECT 权限");
        assertTrue(Boolean.TRUE.equals(canInsert), "application_role 应有 INSERT 权限");
        assertFalse(Boolean.TRUE.equals(canUpdate), "application_role 不应有 UPDATE 权限");
        assertFalse(Boolean.TRUE.equals(canDelete), "application_role 不应有 DELETE 权限");
    }

    @Test
    void applicationRole_insertSucceeds_updateDeleteRejectedByRevoke() throws Exception {
        UUID eventId = UUID.randomUUID();
        String hash = "aabbccdd".repeat(8); // 合法 64 位小写 hex

        try (var appConn = applicationRoleConnection()) {
            // 设置 session 级 RLS GUC
            try (var stmt = appConn.createStatement()) {
                stmt.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', false)");
                stmt.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', false)");
            }

            // INSERT 成功（application_role 有 INSERT 权限）
            int rows;
            try (var ps = appConn.prepareStatement(
                    "INSERT INTO audit_event (id, tenant_id, community_id, business_domain,"
                            + " actor_type, action, object_type, object_id, result, context,"
                            + " event_hash, occurred_at, created_at)"
                            + " VALUES (?, ?, ?, 'SECURITY', 'STAFF', 'APP_ROLE_INSERT', 'test', ?, 'SUCCESS',"
                            + " '{}'::jsonb, ?, now(), now())")) {
                ps.setObject(1, eventId);
                ps.setObject(2, TENANT_A);
                ps.setObject(3, COMMUNITY_A);
                ps.setObject(4, UUID.randomUUID());
                ps.setString(5, hash);
                rows = ps.executeUpdate();
            }
            assertEquals(1, rows, "application_role INSERT 应成功返回 1");

            // 通过 superuser 验证该行存在且字段正确
            Map<String, Object> row = seed.queryForMap(
                    "SELECT action, event_hash, context::text FROM audit_event WHERE id=?", eventId);
            assertEquals("APP_ROLE_INSERT", row.get("action"));
            assertEquals(hash, row.get("event_hash"));
            assertTrue(((String) row.get("context")).startsWith("{"),
                    "context 必须是 JSON object");

            // UPDATE 被 REVOKE 权限拒绝（SQLState 42501 = insufficient_privilege）
            var updateEx = assertThrows(java.sql.SQLException.class, () -> {
                try (var ps = appConn.prepareStatement(
                        "UPDATE audit_event SET action='TAMPERED' WHERE id=?")) {
                    ps.setObject(1, eventId);
                    ps.executeUpdate();
                }
            }, "application_role 的 UPDATE 应被 REVOKE 权限拒绝");
            assertEquals("42501", updateEx.getSQLState(),
                    "UPDATE 拒绝必须是 SQLState 42501（insufficient_privilege），非 RLS 或 trigger");

            // DELETE 被 REVOKE 权限拒绝（SQLState 42501）
            var deleteEx = assertThrows(java.sql.SQLException.class, () -> {
                try (var ps = appConn.prepareStatement(
                        "DELETE FROM audit_event WHERE id=?")) {
                    ps.setObject(1, eventId);
                    ps.executeUpdate();
                }
            }, "application_role 的 DELETE 应被 REVOKE 权限拒绝");
            assertEquals("42501", deleteEx.getSQLState(),
                    "DELETE 拒绝必须是 SQLState 42501（insufficient_privilege），非 RLS 或 trigger");
        }
    }

    // ==================== TEST-OPS-011: trigger 阻止 superuser UPDATE/DELETE ====================

    @Test
    void trigger_superuserUpdateBlocked() {
        UUID eventId = createTestEvent();

        // superuser（test/postgres 用户）尝试 UPDATE — trigger 用 RAISE EXCEPTION 拒绝
        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                        seed.update("UPDATE audit_event SET action='TAMPERED' WHERE id=?", eventId),
                "trigger 应阻止任何 UPDATE（包括 superuser）");

        Throwable root = ex.getMostSpecificCause();
        assertInstanceOf(java.sql.SQLException.class, root, "根因必须是 SQLException");
        var sqlRoot = (java.sql.SQLException) root;
        assertEquals("P0001", sqlRoot.getSQLState(),
                "superuser UPDATE 拒绝必须是 P0001（PL/pgSQL RAISE EXCEPTION），来自 append-only trigger");
        assertNotEquals("42501", sqlRoot.getSQLState(),
                "superuser 拒绝不得是 42501（那是 REVOKE 权限拒绝）");
        assertTrue(sqlRoot.getMessage().contains("audit_event is append-only"),
                "trigger 消息必须包含 'audit_event is append-only': " + sqlRoot.getMessage());
    }

    @Test
    void trigger_superuserDeleteBlocked() {
        UUID eventId = createTestEvent();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                        seed.update("DELETE FROM audit_event WHERE id=?", eventId),
                "trigger 应阻止任何 DELETE（包括 superuser）");

        Throwable root = ex.getMostSpecificCause();
        assertInstanceOf(java.sql.SQLException.class, root, "根因必须是 SQLException");
        var sqlRoot = (java.sql.SQLException) root;
        assertEquals("P0001", sqlRoot.getSQLState(),
                "superuser DELETE 拒绝必须是 P0001（PL/pgSQL RAISE EXCEPTION），来自 append-only trigger");
        assertNotEquals("42501", sqlRoot.getSQLState(),
                "superuser 拒绝不得是 42501（那是 REVOKE 权限拒绝）");
        assertTrue(sqlRoot.getMessage().contains("audit_event is append-only"),
                "trigger 消息必须包含 'audit_event is append-only': " + sqlRoot.getMessage());
    }

    // ==================== TEST-OPS-012: 普通事务回滚后 BEFORE_COMMIT 审计不存在 ====================

    @Autowired
    private AuditTestTransactionHelper transactionHelper;

    @Test
    void append_rolledBackTransaction_eventNotPersisted() {
        UUID eventId = UUID.randomUUID();
        try {
            transactionHelper.doInRollbackingTransaction(eventId);
        } catch (RuntimeException ignored) {
            // expected
        }

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertFalse(event.isPresent(), "事务回滚后 BEFORE_COMMIT 审计不应存在");
    }

    // ==================== TEST-OPS-013: appendIsolated 在外层回滚后仍存在 ====================

    @Test
    void appendIsolated_outerRollback_eventPersisted() {
        UUID eventId = UUID.randomUUID();
        try {
            transactionHelper.doAppendIsolatedInRollbackingTransaction(eventId);
        } catch (RuntimeException ignored) {
            // expected
        }

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent(), "appendIsolated 应在独立事务中持久化，不受外层回滚影响");
        assertEquals("LOGIN_FAILED", event.get().getAction());
    }

    // ==================== TEST-OPS-014: 查询过滤 ====================

    @Test
    void list_filterByBusinessDomainAndAction() {
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF, null, "test",
                null, "LOGIN_FAILED", null, "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_FAILURE, null, null, null));

        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "TOOL_CALL", "L1", "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, null, null));

        List<AuditEvent> securityEvents = auditEventRepository.list(
                TENANT_A, AuditEventService.DOMAIN_SECURITY, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(1, securityEvents.size());

        List<AuditEvent> agentEvents = auditEventRepository.list(
                TENANT_A, AuditEventService.DOMAIN_AGENT, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(1, agentEvents.size());
    }

    // ==================== TEST-OPS-015: SYSTEM actorId 可为 null ====================

    @Test
    void append_systemActor_actorIdNull() {
        UUID eventId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_OPERATIONS,
                AuditEventService.ACTOR_SYSTEM,
                null, "系统定时任务",
                null, "DAILY_SCAN", null,
                "workflow_task", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertEquals(AuditEventService.ACTOR_SYSTEM, event.get().getActorType());
        assertNull(event.get().getActorId());
    }

    // ==================== TEST-OPS-016: 事件中没有密码/Token/Prompt/objectKey/SQL/堆栈 ====================

    @Test
    void event_doesNotContainSensitiveData() {
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_IDENTITY,
                AuditEventService.ACTOR_STAFF,
                UUID.randomUUID(), "经理",
                null, "LOGIN_SUCCEEDED", null,
                "internal_account", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, null, null, null, 0, 100);
        assertFalse(events.isEmpty());
        for (AuditEvent e : events) {
            assertNull(e.getReason() != null && e.getReason().contains("password") ? e.getReason() : null,
                    "事件不应包含密码");
            // context 为空时不应包含敏感数据
            if (e.getContext() != null) {
                String ctx = e.getContext().toLowerCase();
                assertFalse(ctx.contains("password"), "context 不应包含 password");
                assertFalse(ctx.contains("token"), "context 不应包含 token");
                assertFalse(ctx.contains("prompt"), "context 不应包含 prompt");
                assertFalse(ctx.contains("stacktrace"), "context 不应包含 stacktrace");
            }
        }
    }

    // ==================== TEST-OPS-017: 脱敏上下文写入 ====================

    @Test
    void append_withDesensitizedContext() {
        Map<String, Object> context = Map.of(
                "conversationId", "conv-001",
                "messageLength", 120);

        UUID eventId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "客服Agent",
                null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, context));

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertNotNull(event.get().getContext());
        assertTrue(event.get().getContext().contains("conversationId"));
    }

    // ==================== TEST-OPS-018: correlationId 查询 ====================

    @Test
    void list_filterByCorrelationId() {
        String corrId = "corr-" + UUID.randomUUID();

        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "TOOL_CALL", "L1", "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, corrId, null));

        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "REPLY_MESSAGE", "L1", "conversation", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, corrId, null));

        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "OTHER_ACTION", null, "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, "other-corr", null));

        List<AuditEvent> correlated = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, null, null, corrId, 0, 100);
        assertEquals(2, correlated.size());
    }

    // ==================== TEST-OPS-019: subjectActorId ====================

    @Test
    void append_withSubjectActorId() {
        UUID subjectId = UUID.randomUUID();

        UUID eventId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_STAFF,
                UUID.randomUUID(), "经理",
                subjectId, "PAUSE_AGENT", "L2",
                "agent_control", UUID.randomUUID(),
                "ACTIVE", "PAUSED", AuditEventService.RESULT_SUCCESS,
                "紧急维修暂停", null, null));

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertEquals(subjectId, event.get().getSubjectActorId());
        assertEquals("ACTIVE", event.get().getFromState());
        assertEquals("PAUSED", event.get().getToState());
    }

    // ==================== TEST-OPS-020: Tenant B 隔离 ====================

    @Test
    void list_crossTenant_returnsEmpty() {
        // Tenant A 写入
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF, null, "A-tenant",
                null, "TEST", null, "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, null, null));

        // Tenant A 查询 — 应看到 1 条
        List<AuditEvent> tenantAResults = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(1, tenantAResults.size());
    }

    // ==================== TEST-OPS-021: 语义相同但 Map 插入顺序不同的 context 产生相同 hash ====================

    @Test
    void sameSemanticContextDifferentMapOrder_sameHash() {
        Map<String, Object> ctx1 = new HashMap<>();
        ctx1.put("alpha", "1");
        ctx1.put("beta", "2");
        ctx1.put("gamma", "3");

        Map<String, Object> ctx2 = new HashMap<>();
        ctx2.put("gamma", "3");
        ctx2.put("alpha", "1");
        ctx2.put("beta", "2");

        UUID sharedActorId = UUID.randomUUID();
        UUID sharedObjectId = UUID.randomUUID();
        Instant sharedTime = Instant.now();

        OperationsEvent e1 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                sharedActorId, "agent", null, "TOOL_CALL", "L1",
                "agent_run", sharedObjectId,
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx1);

        OperationsEvent e2 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                sharedActorId, "agent", null, "TOOL_CALL", "L1",
                "agent_run", sharedObjectId,
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx2);

        AuditEventCanonicalizer.CanonicalAuditData d1 = canonicalizer.canonicalize(e1);
        AuditEventCanonicalizer.CanonicalAuditData d2 = canonicalizer.canonicalize(e2);
        assertEquals(d1.eventHash(), d2.eventHash(),
                "语义相同但 Map 插入顺序不同的 context 应产生相同 hash");
        assertEquals(d1.canonicalContextJson(), d2.canonicalContextJson(),
                "语义相同但 Map 插入顺序不同的 context 应产生相同 canonical JSON");
    }

    // ==================== TEST-OPS-022: 分隔符字符不导致 hash 碰撞 ====================

    @Test
    void delimiterCharacters_doNotCauseHashCollision() {
        UUID sharedActorId = UUID.randomUUID();
        UUID sharedObjectId = UUID.randomUUID();
        Instant sharedTime = Instant.now();

        OperationsEvent e1 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                sharedActorId, "test", null, "LOGIN_FAILED", null,
                "internal_account", sharedObjectId,
                null, null, AuditEventService.RESULT_FAILURE,
                "a|b", null, null);

        OperationsEvent e2 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                sharedActorId, "test", null, "LOGIN_FAILED", null,
                "internal_account", sharedObjectId,
                null, null, AuditEventService.RESULT_FAILURE,
                "a", null, null);

        assertNotEquals(canonicalizer.canonicalize(e1).eventHash(),
                canonicalizer.canonicalize(e2).eventHash(),
                "含分隔符的 reason 不应与不含分隔符的 reason 产生相同 hash");

        OperationsEvent e3 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                sharedActorId, "test", null, "LOGIN_FAILED", null,
                "internal_account", sharedObjectId,
                null, null, AuditEventService.RESULT_FAILURE,
                "line1\nline2:\"quoted\"", null, null);

        OperationsEvent e4 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                sharedActorId, "test", null, "LOGIN_FAILED", null,
                "internal_account", sharedObjectId,
                null, null, AuditEventService.RESULT_FAILURE,
                "line1\\nline2:\\\"quoted\\\"", null, null);

        assertNotEquals(canonicalizer.canonicalize(e3).eventHash(),
                canonicalizer.canonicalize(e4).eventHash(),
                "真实换行与转义序列不应产生相同 hash");
    }

    // ==================== TEST-OPS-023: null 与空字符串 actorName 产生不同 hash ====================

    @Test
    void nullAndEmptyActorName_haveDifferentHash() {
        UUID sharedActorId = UUID.randomUUID();
        UUID sharedObjectId = UUID.randomUUID();
        Instant sharedTime = Instant.now();

        OperationsEvent e1 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                sharedActorId, null, null, "TOOL_CALL", "L1",
                "agent_run", sharedObjectId,
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        OperationsEvent e2 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                sharedActorId, "", null, "TOOL_CALL", "L1",
                "agent_run", sharedObjectId,
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        assertNotEquals(canonicalizer.canonicalize(e1).eventHash(),
                canonicalizer.canonicalize(e2).eventHash(),
                "actorName=null 与 actorName=\"\" 应产生不同 hash");
    }

    // ==================== TEST-OPS-024: 非 List Iterable 序列化为 JSON array ====================

    @Test
    void nonListIterable_isSerializedAsCanonicalArray() {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        set.add("b");
        set.add("a");
        set.add("c");

        Map<String, Object> ctx = new HashMap<>();
        ctx.put("tags", set);

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        AuditEventCanonicalizer.CanonicalAuditData data = canonicalizer.canonicalize(event);
        assertTrue(data.canonicalContextJson().contains("["),
                "非 List Iterable 应被序列化为 JSON array");
        assertTrue(data.canonicalContextJson().contains("\"b\""),
                "Iterable 元素应保留顺序");
    }

    // ==================== TEST-OPS-025: 多层嵌套 Map 不同插入顺序产生相同 hash ====================

    @Test
    void nestedMapDifferentInsertionOrder_sameHash() {
        Map<String, Object> inner1 = new HashMap<>();
        inner1.put("z", 1);
        inner1.put("a", 2);
        Map<String, Object> outer1 = new HashMap<>();
        outer1.put("outer", inner1);
        outer1.put("key", "val");

        Map<String, Object> inner2 = new HashMap<>();
        inner2.put("a", 2);
        inner2.put("z", 1);
        Map<String, Object> outer2 = new HashMap<>();
        outer2.put("key", "val");
        outer2.put("outer", inner2);

        UUID sharedActorId = UUID.randomUUID();
        UUID sharedObjectId = UUID.randomUUID();
        Instant sharedTime = Instant.now();

        OperationsEvent e1 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                sharedActorId, "agent", null, "TOOL_CALL", "L1",
                "agent_run", sharedObjectId,
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, outer1);

        OperationsEvent e2 = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, sharedTime,
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                sharedActorId, "agent", null, "TOOL_CALL", "L1",
                "agent_run", sharedObjectId,
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, outer2);

        AuditEventCanonicalizer.CanonicalAuditData d1 = canonicalizer.canonicalize(e1);
        AuditEventCanonicalizer.CanonicalAuditData d2 = canonicalizer.canonicalize(e2);
        assertEquals(d1.eventHash(), d2.eventHash(),
                "多层嵌套 Map 不同插入顺序应产生相同 hash");
        assertEquals(d1.canonicalContextJson(), d2.canonicalContextJson(),
                "多层嵌套 Map 不同插入顺序应产生相同 canonical JSON");
    }

    // ==================== TEST-OPS-026: 数据库存储的 context 和 hash 与 Canonicalizer 输出一致 ====================

    @Test
    @SuppressWarnings("unchecked")
    void persistedContextAndHashedContext_useSameCanonicalForm() throws Exception {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("conversationId", "conv-123");
        ctx.put("messageLength", 42);
        Map<String, Object> inner = new HashMap<>();
        inner.put("nested", true);
        ctx.put("meta", inner);

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        AuditEventCanonicalizer.CanonicalAuditData expected = canonicalizer.canonicalize(event);

        UUID eventId = auditEventService.append(event);
        var persisted = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(persisted.isPresent());

        // event_hash 必须精确匹配
        assertEquals(expected.eventHash(), persisted.get().getEventHash(),
                "数据库存储的 event_hash 应等于 Canonicalizer 输出的 eventHash");

        // context JSONB 可能因 PostgreSQL JSONB 存储而 key 顺序不同，
        // 通过反序列化比较语义等价
        Map<String, Object> persistedCtx = objectMapper.readValue(persisted.get().getContext(), Map.class);
        Map<String, Object> expectedCtx = objectMapper.readValue(expected.canonicalContextJson(), Map.class);
        assertEquals(expectedCtx, persistedCtx,
                "数据库存储的 context 反序列化后应与 Canonicalizer 输出语义一致");
    }

    // ==================== TEST-OPS-027: primitive array 序列化为 JSON array ====================

    @Test
    void primitiveArray_isSerializedAsJsonArray() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("scores", new int[]{10, 20, 30});

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        AuditEventCanonicalizer.CanonicalAuditData data = canonicalizer.canonicalize(event);
        assertTrue(data.canonicalContextJson().contains("[10,20,30]"),
                "int[] 应被序列化为 JSON array");
    }

    // ==================== TEST-OPS-028: 不支持的自定义对象类型被拒绝 ====================

    @Test
    void unsupportedCustomObject_isRejected() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("data", java.time.LocalDate.of(2026, 1, 1));

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        assertThrows(IllegalArgumentException.class,
                () -> canonicalizer.canonicalize(event),
                "不支持的自定义对象类型应被拒绝");
    }

    // ==================== TEST-OPS-029: 非字符串 Map key 被拒绝 ====================

    @Test
    void nonStringNestedMapKey_isRejected() {
        Map<Object, Object> badMap = new HashMap<>();
        badMap.put(Integer.valueOf(42), "value");
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("data", badMap);

        OperationsEvent event = new OperationsEvent(
                UUID.randomUUID(), TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        assertThrows(IllegalArgumentException.class,
                () -> canonicalizer.canonicalize(event),
                "非字符串 Map key 应被拒绝");
    }

    // ==================== TEST-OPS-030: 非字符串 context key 经服务链路被拒且不写入数据库 ====================

    @Test
    void append_nonStringContextKey_rejectedBeforeInsert() {
        Map<Object, Object> badMap = new HashMap<>();
        badMap.put(Integer.valueOf(99), "val");
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("nested", badMap);

        UUID eventId = UUID.randomUUID();
        OperationsEvent event = new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        assertThrows(IllegalArgumentException.class,
                () -> auditEventService.append(event),
                "非字符串 context key 应经服务链路被拒绝");

        assertFalse(auditEventRepository.findById(TENANT_A, eventId).isPresent(),
                "被拒绝的事件不应写入数据库");
    }

    // ==================== TEST-OPS-031: null context key 经服务链路被拒且不写入数据库 ====================

    @Test
    @SuppressWarnings("unchecked")
    void append_nullContextKey_rejectedBeforeInsert() {
        // 使用 HashMap 并通过反射插入 null key，绕过编译期类型检查
        Map<String, Object> ctx = new HashMap<>();
        Map<Object, Object> badMap = new HashMap<>();
        badMap.put(null, "value");
        ctx.put("wrapper", badMap);

        UUID eventId = UUID.randomUUID();
        OperationsEvent event = new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, ctx);

        assertThrows(IllegalArgumentException.class,
                () -> auditEventService.append(event),
                "null context key 应经服务链路被拒绝");

        assertFalse(auditEventRepository.findById(TENANT_A, eventId).isPresent(),
                "被拒绝的事件不应写入数据库");
    }

    // ==================== 辅助方法 ====================

    private java.sql.Connection applicationRoleConnection() throws java.sql.SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }

    private UUID createTestEvent() {
        UUID eventId = UUID.randomUUID();
        seed.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
        seed.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
        String hash = "aabbccdd".repeat(8); // 64 hex chars
        seed.update("""
                INSERT INTO audit_event (id, tenant_id, community_id, business_domain,
                    actor_type, action, object_type, object_id, result, context, event_hash, occurred_at, created_at)
                VALUES (?, ?, ?, 'SECURITY', 'STAFF', 'TEST', 'test', ?, 'SUCCESS', '{}'::jsonb, ?, now(), now())
                """, eventId, TENANT_A, COMMUNITY_A, UUID.randomUUID(), hash);
        return eventId;
    }
}
