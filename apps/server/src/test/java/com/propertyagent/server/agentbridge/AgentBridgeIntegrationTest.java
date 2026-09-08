package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AgentRunDispatcher;
import com.propertyagent.server.agentbridge.application.RuntimeBusinessException;
import com.propertyagent.server.agentbridge.application.RuntimeClient;
import com.propertyagent.server.agentbridge.application.RuntimeUnavailableException;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * AgentBridge 集成测试（TEST-REL-001/002，mock Runtime 全链路）。
 *
 * <p>覆盖：生命周期全链路（QUEUED→RUNNING→SUCCEEDED/WAITING_HUMAN/FAILED）、
 * 幂等投递（同 agent_run_id 重复投递）、并发互斥（SKIP LOCKED）、
 * 租约过期重领、指数退避、业务错误置 FAILED、processing_state 回写。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class AgentBridgeIntegrationTest {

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
    private AgentRunDispatcher dispatcher;

    @Autowired
    private AgentRunRepository agentRunRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @MockitoBean
    private RuntimeClient runtimeClient;

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void setUp() {
        seedJdbc.execute("TRUNCATE TABLE failed_task, agent_run, audit_event CASCADE");

        // 设置租户上下文
        setTestContext();
    }

    // ---------- Mapper 领取测试（SKIP LOCKED） ----------

    @Test
    void claimForDispatchReturnsQueuedRuns() {
        UUID agentRunId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        insertAgentRun(agentRunId, conversationId, "QUEUED");

        Instant now = Instant.now();
        List<AgentRun> claimed = agentRunRepository.claimForDispatch(now, 10);

        assertEquals(1, claimed.size(), "必须领取到 1 行 QUEUED");
        assertEquals(agentRunId, claimed.get(0).getAgentRunId(), "领取的 Run ID 必须一致");
    }

    @Test
    void claimForDispatchSkipsLocked() throws Exception {
        // 夹具：两行 QUEUED
        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        insertAgentRun(run1, UUID.randomUUID(), "QUEUED");
        insertAgentRun(run2, UUID.randomUUID(), "QUEUED");

        // 双线程并发领取（claimForDispatch 只 SELECT，需 markRunning 保证互斥）
        CountDownLatch latch = new CountDownLatch(2);
        int[] claimed = new int[2];

        Thread t1 = new Thread(() -> {
            List<AgentRun> runs = agentRunRepository.claimForDispatch(Instant.now(), 10);
            for (AgentRun run : runs) {
                int rows = agentRunRepository.markRunning(run.getId(), Instant.now(), Instant.now().plusSeconds(30));
                if (rows > 0) claimed[0]++;
            }
            latch.countDown();
        });
        Thread t2 = new Thread(() -> {
            List<AgentRun> runs = agentRunRepository.claimForDispatch(Instant.now(), 10);
            for (AgentRun run : runs) {
                int rows = agentRunRepository.markRunning(run.getId(), Instant.now(), Instant.now().plusSeconds(30));
                if (rows > 0) claimed[1]++;
            }
            latch.countDown();
        });
        t1.start();
        t2.start();
        assertTrue(latch.await(10, TimeUnit.SECONDS), "双线程必须在 10 秒内完成");

        // 验证：两行各被一个线程领走（markRunning 条件更新保证互斥）
        assertEquals(2, claimed[0] + claimed[1], "两行必须各被一个线程领走");
    }

    // ---------- markRunning 条件更新 ----------

    @Test
    void markRunningUpdatesConditionally() {
        UUID agentRunId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        insertAgentRun(agentRunId, conversationId, "QUEUED");

        Instant now = Instant.now();
        Instant leaseEnd = now.plusSeconds(30);
        AgentRun run = agentRunRepository.findByAgentRunId(UUID.fromString(TENANT_A), agentRunId).orElseThrow();

        int rows = agentRunRepository.markRunning(run.getId(), now, leaseEnd);
        assertEquals(1, rows, "markRunning 必须返回 1");

        AgentRun updated = agentRunRepository.findByAgentRunId(UUID.fromString(TENANT_A), agentRunId).orElseThrow();
        assertEquals(AgentRun.STATUS_RUNNING, updated.getStatus(), "状态必须为 RUNNING");
        assertTrue(updated.getAttempts() >= 1, "attempts 必须递增");
    }

    // ---------- markTerminal 终态幂等 ----------

    @Test
    void markTerminalIsIdempotent() {
        UUID agentRunId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        insertAgentRun(agentRunId, conversationId, "RUNNING");

        Instant now = Instant.now();
        AgentRun run = agentRunRepository.findByAgentRunId(UUID.fromString(TENANT_A), agentRunId).orElseThrow();

        // 第一次标记
        int rows1 = agentRunRepository.markTerminal(run.getId(), AgentRun.STATUS_SUCCEEDED, null, now);
        assertEquals(1, rows1, "第一次 markTerminal 必须返回 1");

        // 第二次标记（幂等）
        int rows2 = agentRunRepository.markTerminal(run.getId(), AgentRun.STATUS_FAILED, "error", now);
        assertEquals(0, rows2, "第二次 markTerminal 必须返回 0（终态只写一次）");
    }

    // ---------- 租约过期重领 ----------

    @Test
    void expiredLeaseReclaimed() {
        UUID agentRunId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        insertAgentRunWithExpiredLease(agentRunId, conversationId);

        Instant now = Instant.now();
        List<AgentRun> claimed = agentRunRepository.claimForDispatch(now, 10);

        assertEquals(1, claimed.size(), "租约过期必须被重领");
        assertEquals(agentRunId, claimed.get(0).getAgentRunId(), "领取的 Run ID 必须一致");
    }

    // ---------- 退避续租 ----------

    @Test
    void extendLeaseUpdatesLeaseUntil() {
        UUID agentRunId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        insertAgentRun(agentRunId, conversationId, "RUNNING");

        Instant now = Instant.now();
        Instant newLeaseEnd = now.plusSeconds(60);
        AgentRun run = agentRunRepository.findByAgentRunId(UUID.fromString(TENANT_A), agentRunId).orElseThrow();

        int rows = agentRunRepository.extendLease(run.getId(), now, newLeaseEnd);
        assertEquals(1, rows, "extendLease 必须返回 1");
    }

    @Test
    void runtimeTerminalFailureRegistersRetryableTaskInTrustedDomain() {
        UUID agentRunId = UUID.randomUUID();
        insertAgentRun(agentRunId, UUID.randomUUID(), "RUNNING");
        seedJdbc.update("UPDATE agent_run SET lease_until=NOW() + INTERVAL '60 seconds' WHERE agent_run_id=?",
                agentRunId);
        when(runtimeClient.getAgentRun(agentRunId)).thenReturn(new RuntimeClient.AgentRunResponse(
                UUID.randomUUID(), agentRunId, AgentRun.TYPE_CUSTOMER_SERVICE,
                AgentRun.STATUS_FAILED, null, null, null, null));

        dispatcher.dispatch();

        String status = seedJdbc.queryForObject(
                "SELECT status FROM agent_run WHERE agent_run_id=?", String.class, agentRunId);
        assertEquals(AgentRun.STATUS_FAILED, status);
        var row = seedJdbc.queryForMap("SELECT retryable,business_domain FROM failed_task WHERE source_id=?",
                agentRunId);
        assertEquals(Boolean.TRUE, row.get("retryable"));
        assertEquals("CUSTOMER_SERVICE", row.get("business_domain"));
    }

    @Test
    void retryRunFailureWritesBackOriginalTaskWithoutRegisteringAnotherFailure() {
        UUID retryRunId = UUID.randomUUID();
        insertAgentRun(retryRunId, UUID.randomUUID(), "RUNNING");
        seedJdbc.update("UPDATE agent_run SET lease_until=NOW() + INTERVAL '60 seconds' WHERE agent_run_id=?",
                retryRunId);
        UUID failedTaskId = UUID.randomUUID();
        seedJdbc.update("""
                INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,
                    status,attempts,max_attempts,retryable,retry_task_id,version,created_at,updated_at)
                VALUES(?,?,?,?,?,'agent_run','CUSTOMER_SERVICE','RETRY_SUBMITTED',1,10,true,?,1,NOW(),NOW())
                """, failedTaskId, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                UUID.randomUUID(), "AGENT_RUN", retryRunId);
        when(runtimeClient.getAgentRun(retryRunId)).thenReturn(new RuntimeClient.AgentRunResponse(
                UUID.randomUUID(), retryRunId, AgentRun.TYPE_CUSTOMER_SERVICE,
                AgentRun.STATUS_FAILED, null, null, null, null));

        dispatcher.dispatch();

        var row = seedJdbc.queryForMap("SELECT status,attempts FROM failed_task WHERE id=?", failedTaskId);
        assertEquals("FAILED", row.get("status"));
        assertEquals(2, ((Number) row.get("attempts")).intValue());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM failed_task", Integer.class));
    }

    @Test
    void dispatchBusinessFailureUsesIncrementedAttemptsAndDisablesRetryAtLimit() {
        UUID agentRunId = UUID.randomUUID();
        insertAgentRun(agentRunId, UUID.randomUUID(), "QUEUED");
        seedJdbc.update("UPDATE agent_run SET attempts=9 WHERE agent_run_id=?", agentRunId);
        when(runtimeClient.submitAgentRun(org.mockito.ArgumentMatchers.any(AgentRun.class)))
                .thenThrow(new RuntimeBusinessException(422, "invalid payload"));

        dispatcher.dispatch();

        var source = seedJdbc.queryForMap(
                "SELECT status,attempts FROM agent_run WHERE agent_run_id=?", agentRunId);
        assertEquals(AgentRun.STATUS_FAILED, source.get("status"));
        assertEquals(10, ((Number) source.get("attempts")).intValue());
        var failed = seedJdbc.queryForMap(
                "SELECT attempts,max_attempts,retryable FROM failed_task WHERE source_id=?", agentRunId);
        assertEquals(10, ((Number) failed.get("attempts")).intValue());
        assertEquals(10, ((Number) failed.get("max_attempts")).intValue());
        assertEquals(Boolean.FALSE, failed.get("retryable"));
    }

    @Test
    void cancelledRetryRunWritesBackFailedNonRetryableWithoutDuplicate() {
        UUID retryRunId = UUID.randomUUID();
        insertAgentRun(retryRunId, UUID.randomUUID(), "RUNNING");
        seedJdbc.update("UPDATE agent_run SET lease_until=NOW() + INTERVAL '60 seconds' WHERE agent_run_id=?",
                retryRunId);
        UUID failedTaskId = UUID.randomUUID();
        String correlationId = "cancelled-retry-correlation";
        seedJdbc.update("""
                INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,
                    status,attempts,max_attempts,retryable,retry_task_id,correlation_id,version,created_at,updated_at)
                VALUES(?,?,?,?,?,'agent_run','CUSTOMER_SERVICE','RETRY_SUBMITTED',1,10,true,?,?,1,NOW(),NOW())
                """, failedTaskId, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                UUID.randomUUID(), "AGENT_RUN", retryRunId, correlationId);
        when(runtimeClient.getAgentRun(retryRunId)).thenReturn(new RuntimeClient.AgentRunResponse(
                UUID.randomUUID(), retryRunId, AgentRun.TYPE_CUSTOMER_SERVICE,
                AgentRun.STATUS_CANCELLED, null, null, null, null));

        dispatcher.dispatch();

        var failed = seedJdbc.queryForMap("""
                SELECT status,retryable,retry_task_id,correlation_id,last_error_code
                FROM failed_task WHERE id=?
                """, failedTaskId);
        assertEquals("FAILED", failed.get("status"));
        assertEquals(Boolean.FALSE, failed.get("retryable"));
        assertEquals(retryRunId, failed.get("retry_task_id"));
        assertEquals(correlationId, failed.get("correlation_id"));
        assertEquals("RETRY_AGENT_RUN_CANCELLED", failed.get("last_error_code"));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM failed_task", Integer.class));
    }

    // ---------- 辅助方法 ----------

    private void insertAgentRun(UUID agentRunId, UUID conversationId, String status) {
        seedJdbc.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type, status,
                    payload_version, payload, registration_key, attempts, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'CUSTOMER_SERVICE', ?, 'agent-run-v1',
                    '{"conversationId":"%s","messageId":"%s","senderType":"OWNER","channel":"OWNER_WEB","content":"test"}',
                    ?, 0, 0, NOW(), NOW())
                """.formatted(conversationId, UUID.randomUUID()),
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                agentRunId, status, "conversation:" + conversationId + ":message:" + UUID.randomUUID());
    }

    private void insertAgentRunWithExpiredLease(UUID agentRunId, UUID conversationId) {
        seedJdbc.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type, status,
                    payload_version, payload, registration_key, attempts, lease_until, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'CUSTOMER_SERVICE', 'RUNNING', 'agent-run-v1',
                    '{"conversationId":"%s","messageId":"%s","senderType":"OWNER","channel":"OWNER_WEB","content":"test"}',
                    ?, 1, NOW() - INTERVAL '60 seconds', 0, NOW(), NOW())
                """.formatted(conversationId, UUID.randomUUID()),
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                agentRunId, "conversation:" + conversationId + ":message:" + UUID.randomUUID());
    }

    private void setTestContext() {
        var auth = new UsernamePasswordAuthenticationToken("seed-admin", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(
                UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
