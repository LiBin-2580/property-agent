package com.propertyagent.server.operations;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.AuditIdempotencyConflictException;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 审计事件并发集成测试。
 *
 * <p>使用真实 PostgreSQL/Testcontainers，两个线程同时提交同一个 eventId。
 * 不使用 sleep 伪造并发，使用 CyclicBarrier 同步起跑。</p>
 */
@SpringBootTest
@Testcontainers
class AuditEventConcurrencyIntegrationTest {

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
        // seed runs outside test transaction — can see committed rows from threads
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
    }

    /** Count rows via seed (superuser, outside test transaction). */
    private long countAuditEvents() {
        // Set RLS GUCs so the query can see Tenant A rows
        seed.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
        seed.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
        return seed.queryForObject("SELECT count(*) FROM audit_event WHERE tenant_id = ?",
                Long.class, TENANT_A);
    }

    /**
     * 同 eventId + 同 payload：两线程均成功，DB 仅一条。
     */
    @Test
    void sameEventIdSamePayload_concurrent_onlyOneRow() throws Exception {
        UUID eventId = UUID.randomUUID();
        OperationsEvent baseEvent = new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        AtomicReference<Exception> t1Error = new AtomicReference<>();
        AtomicReference<Exception> t2Error = new AtomicReference<>();

        Thread t1 = new Thread(() -> {
            try {
                setTenantContext();
                barrier.await();
                auditEventService.append(baseEvent);
            } catch (Exception e) {
                t1Error.set(e);
            } finally {
                clearTenantContext();
                done.countDown();
            }
        });

        Thread t2 = new Thread(() -> {
            try {
                setTenantContext();
                barrier.await();
                auditEventService.append(baseEvent);
            } catch (Exception e) {
                t2Error.set(e);
            } finally {
                clearTenantContext();
                done.countDown();
            }
        });

        t1.start();
        t2.start();
        assertTrue(done.await(30, java.util.concurrent.TimeUnit.SECONDS), "线程超时");

        // 两线程均不应抛异常
        assertNull(t1Error.get(), "线程1不应抛异常: " + t1Error.get());
        assertNull(t2Error.get(), "线程2不应抛异常: " + t2Error.get());

        // DB 仅一条（通过 seed 查询，不受测试事务快照影响）
        assertEquals(1, countAuditEvents(), "同一 eventId 同 payload 并发插入应只保留一条");
    }

    /**
     * 同 eventId + 不同 payload：一成功一冲突，DB 仍只有一条。
     */
    @Test
    void sameEventIdDifferentPayload_concurrent_oneConflict() throws Exception {
        UUID eventId = UUID.randomUUID();
        OperationsEvent event1 = new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent-A", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        OperationsEvent event2 = new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT, AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent-B", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        AtomicReference<Exception> t1Error = new AtomicReference<>();
        AtomicReference<Exception> t2Error = new AtomicReference<>();

        Thread t1 = new Thread(() -> {
            try {
                setTenantContext();
                barrier.await();
                auditEventService.append(event1);
            } catch (Exception e) {
                t1Error.set(e);
            } finally {
                clearTenantContext();
                done.countDown();
            }
        });

        Thread t2 = new Thread(() -> {
            try {
                setTenantContext();
                barrier.await();
                auditEventService.append(event2);
            } catch (Exception e) {
                t2Error.set(e);
            } finally {
                clearTenantContext();
                done.countDown();
            }
        });

        t1.start();
        t2.start();
        assertTrue(done.await(30, java.util.concurrent.TimeUnit.SECONDS), "线程超时");

        // 恰好一方成功，另一方冲突
        long successCount = 0;
        long conflictCount = 0;
        if (t1Error.get() == null) successCount++;
        else if (t1Error.get() instanceof AuditIdempotencyConflictException) conflictCount++;
        else fail("线程1意外异常: " + t1Error.get());

        if (t2Error.get() == null) successCount++;
        else if (t2Error.get() instanceof AuditIdempotencyConflictException) conflictCount++;
        else fail("线程2意外异常: " + t2Error.get());

        assertEquals(1, successCount, "应恰好一方成功");
        assertEquals(1, conflictCount, "应恰好一方冲突");

        // DB 仍只有一条
        assertEquals(1, countAuditEvents(), "同 eventId 不同 payload 并发后 DB 仍应只有一条");
    }

    private void setTenantContext() {
        var auth = new UsernamePasswordAuthenticationToken("concurrent-test", null, List.of());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void clearTenantContext() {
        SecurityContextHolder.clearContext();
    }
}
