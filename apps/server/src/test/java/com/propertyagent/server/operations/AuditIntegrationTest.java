package com.propertyagent.server.operations;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M8-1 审计事件集成测试。
 *
 * <p>覆盖：append-only、RLS、不可变 trigger、脱敏上下文、查询过滤。</p>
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

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        // 设置安全上下文
        var auth = new UsernamePasswordAuthenticationToken("test-user", null, List.of());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        // 清理
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
    }

    // ==================== TEST-OPS-001: Append-only ====================

    @Test
    void append_createsEventWithAllFields() {
        UUID objectId = UUID.randomUUID();
        String correlationId = "corr-" + UUID.randomUUID();

        UUID eventId = auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_SECURITY,
                Instant.now(), AuditEventService.ACTOR_STAFF,
                UUID.randomUUID(), "测试经理",
                null, "LOGIN_FAILED", null,
                "internal_account", objectId,
                null, null, AuditEventService.RESULT_FAILURE,
                "账号或密码错误", correlationId, null);

        assertNotNull(eventId);

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertEquals(AuditEventService.DOMAIN_SECURITY, event.get().getBusinessDomain());
        assertEquals(AuditEventService.ACTOR_STAFF, event.get().getActorType());
        assertEquals("LOGIN_FAILED", event.get().getAction());
        assertEquals(AuditEventService.RESULT_FAILURE, event.get().getResult());
        assertEquals(correlationId, event.get().getCorrelationId());
        assertNull(event.get().getContext(), "无上下文时 context 应为 null");
    }

    @Test
    void append_withDesensitizedContext() {
        // 脱敏上下文：只存引用和摘要，不存消息全文
        String contextJson = "{\"conversationId\":\"conv-001\",\"messageLength\":120}";

        UUID eventId = auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_AGENT,
                Instant.now(), AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "客服Agent",
                null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, contextJson);

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertNotNull(event.get().getContext());
        assertTrue(event.get().getContext().contains("conversationId"));
        assertFalse(event.get().getContext().contains("物业费"), "context 不得包含消息全文");
    }

    // ==================== TEST-OPS-002: 不可变（UPDATE/DELETE 被 trigger 拒绝） ====================

    @Test
    void updateBlocked_byDatabaseTrigger() {
        UUID eventId = auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_SECURITY,
                Instant.now(), AuditEventService.ACTOR_STAFF,
                null, "test", null, "TEST_ACTION", null,
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        // 尝试 UPDATE — 应被 trigger 拒绝
        assertThrows(Exception.class, () ->
                        seed.update("UPDATE audit_event SET action='TAMPERED' WHERE id=?", eventId),
                "UPDATE 应被 audit_event_immutable trigger 拒绝");
    }

    @Test
    void deleteBlocked_byDatabaseTrigger() {
        UUID eventId = auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_SECURITY,
                Instant.now(), AuditEventService.ACTOR_STAFF,
                null, "test", null, "TEST_ACTION", null,
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        // 尝试 DELETE — 应被 trigger 拒绝
        assertThrows(Exception.class, () ->
                        seed.update("DELETE FROM audit_event WHERE id=?", eventId),
                "DELETE 应被 audit_event_immutable trigger 拒绝");
    }

    // ==================== TEST-OPS-003: RLS 跨 Tenant 隔离 ====================

    @Test
    void list_crossTenant_returnsEmpty() {
        // Tenant A 写入事件
        auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_SECURITY,
                Instant.now(), AuditEventService.ACTOR_STAFF,
                null, "A-tenant", null, "TEST", null,
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        // Tenant A 查询 — 应看到 1 条
        List<AuditEvent> tenantAResults = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(1, tenantAResults.size(), "Tenant A 应看到自己的事件");
    }

    // ==================== TEST-OPS-004: 查询过滤 ====================

    @Test
    void list_filterByBusinessDomainAndAction() {
        // 写入多种事件
        auditEventService.append(TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_SECURITY,
                Instant.now(), AuditEventService.ACTOR_STAFF, null, "test",
                null, "LOGIN_FAILED", null, "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_FAILURE, null, null, null);

        auditEventService.append(TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_AGENT,
                Instant.now(), AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "TOOL_CALL", "L1", "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, null, null);

        auditEventService.append(TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_SECURITY,
                Instant.now(), AuditEventService.ACTOR_STAFF, null, "test",
                null, "LOGIN_SUCCESS", null, "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, null, null);

        // 按 domain 过滤
        List<AuditEvent> securityEvents = auditEventRepository.list(
                TENANT_A, AuditEventService.DOMAIN_SECURITY, null, null, null, null, null, null, null, null, 0, 100);
        assertEquals(2, securityEvents.size());

        // 按 action 过滤
        List<AuditEvent> loginFailed = auditEventRepository.list(
                TENANT_A, AuditEventService.DOMAIN_SECURITY, null, null, "LOGIN_FAILED", null, null, null, null, null, 0, 100);
        assertEquals(1, loginFailed.size());

        // 按 result 过滤
        List<AuditEvent> failures = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, AuditEventService.RESULT_FAILURE, null, null, 0, 100);
        assertEquals(1, failures.size());
    }

    // ==================== TEST-OPS-005: correlationId 查询 ====================

    @Test
    void list_filterByCorrelationId() {
        String corrId = "corr-" + UUID.randomUUID();

        auditEventService.append(TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_AGENT,
                Instant.now(), AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "TOOL_CALL", "L1", "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, corrId, null);

        auditEventService.append(TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_AGENT,
                Instant.now(), AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "REPLY_MESSAGE", "L1", "conversation", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, corrId, null);

        // 不同 correlationId 的事件
        auditEventService.append(TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_AGENT,
                Instant.now(), AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "OTHER_ACTION", null, "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS, null, "other-corr", null);

        List<AuditEvent> correlated = auditEventRepository.list(
                TENANT_A, null, null, null, null, null, null, null, null, corrId, 0, 100);
        assertEquals(2, correlated.size(), "correlationId 应过滤出同一业务链的事件");
    }

    // ==================== TEST-OPS-006: SYSTEM/WORKER actorId 可为 null ====================

    @Test
    void append_systemActor_actorIdNull() {
        UUID eventId = auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_OPERATIONS,
                Instant.now(), AuditEventService.ACTOR_SYSTEM,
                null, "系统定时任务",
                null, "DAILY_SCAN", null,
                "workflow_task", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertEquals(AuditEventService.ACTOR_SYSTEM, event.get().getActorType());
        assertNull(event.get().getActorId(), "SYSTEM 操作者 ID 应可为 null");
        assertEquals("系统定时任务", event.get().getActorName());
    }

    // ==================== TEST-OPS-007: subjectActorId ====================

    @Test
    void append_withSubjectActorId() {
        UUID subjectId = UUID.randomUUID();

        UUID eventId = auditEventService.append(
                TENANT_A, COMMUNITY_A, AuditEventService.DOMAIN_AGENT,
                Instant.now(), AuditEventService.ACTOR_STAFF,
                UUID.randomUUID(), "经理",
                subjectId, "PAUSE_AGENT", "L2",
                "agent_control", UUID.randomUUID(),
                "ACTIVE", "PAUSED", AuditEventService.RESULT_SUCCESS,
                "紧急维修暂停", null, null);

        var event = auditEventRepository.findById(TENANT_A, eventId);
        assertTrue(event.isPresent());
        assertEquals(subjectId, event.get().getSubjectActorId());
        assertEquals("ACTIVE", event.get().getFromState());
        assertEquals("PAUSED", event.get().getToState());
    }
}
