package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 同一幂等键并发测试（真实 PostgreSQL，无 Mock/Spy，完全对称线程）。
 *
 * <p>所有线程通过同一个生产入口 testHelper.executeInTransaction() 调用
 * AgentControlPauseIdempotencyService.execute()，无任何直接 Mapper 调用。
 * PostgreSQL 行锁语义决定最终行为：首个胜出线程执行 supplier 并提交 COMPLETED，
 * 其余线程在锁释放后重放 COMPLETED 响应或观察 RUNNING 返回 TASK_IN_PROGRESS。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class AgentControlConcurrentIdempotencyTest {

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
        registry.add("app.seed.tenant-id", () -> TENANT_A.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_A.toString());
    }

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private AgentControlConcurrentTestHelper testHelper;

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("DELETE FROM idempotency_record");

        var auth = new UsernamePasswordAuthenticationToken("test-user", null, List.of());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void sameKeySamePayload_concurrent_executesSupplierOnce() throws Exception {
        // All 4 threads use the EXACT same rawKey, requestHash, and supplier
        String rawKey = "concurrent-real-" + UUID.randomUUID();
        String requestHash = com.propertyagent.server.agentbridge.application.AgentControlPauseIdempotencyService
                .generateRequestHash("AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "对称并发");
        String storageKey = computeStorageKey(rawKey);

        // Shared supplier counter — every thread passes the same supplier
        AtomicInteger supplierCount = new AtomicInteger(0);
        // Fixed response ID so we can verify all replays carry the same ID
        UUID sharedResponseId = UUID.randomUUID();

        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        ConcurrentLinkedQueue<AgentControlManagementService.AgentControlResponse> successes =
                new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<String> errorCodes = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<String> unexpectedErrors = new ConcurrentLinkedQueue<>();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        // Each thread: independent SecurityContext + TenantContext
                        var auth = new UsernamePasswordAuthenticationToken("thread-" + i, null, List.of());
                        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
                        SecurityContextHolder.getContext().setAuthentication(auth);
                        try {
                            barrier.await();
                            // All threads call the same production entry point
                            var result = testHelper.executeInTransaction(
                                    TENANT_A, rawKey, requestHash, () -> {
                                        supplierCount.incrementAndGet();
                                        return new AgentControlManagementService.AgentControlResponse(
                                                sharedResponseId, "AGENT",
                                                AgentScopeConstants.CUSTOMER_SERVICE,
                                                "客服 Agent", "PAUSED", "对称并发",
                                                "admin", java.time.Instant.now(), "0");
                                    });
                            successes.add(result);
                        } catch (com.propertyagent.server.shared.BusinessException e) {
                            errorCodes.add(e.getCode());
                        } catch (Exception e) {
                            unexpectedErrors.add(e.getClass().getSimpleName() + ": " + e.getMessage());
                        } finally {
                            TenantContext.clear();
                            SecurityContextHolder.clearContext();
                        }
                    })).toList();
            for (var f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        // No unexpected errors
        assertTrue(unexpectedErrors.isEmpty(),
                "不得有意外异常: " + unexpectedErrors);

        // All 4 threads must produce a result or known error
        assertEquals(threads, successes.size() + errorCodes.size(),
                "所有线程必须有明确结果");

        // Supplier must execute exactly once (the thread that wins the claim)
        assertEquals(1, supplierCount.get(),
                "supplier 必须恰好执行一次，实际=" + supplierCount.get());

        // All successful responses must be identical (PAUSED, same ID/state/reason/version)
        if (!successes.isEmpty()) {
            AgentControlManagementService.AgentControlResponse first = successes.iterator().next();
            for (var r : successes) {
                assertEquals(first.id(), r.id(), "所有成功响应的 id 必须相同");
                assertEquals("PAUSED", r.state(), "所有成功响应的 state 必须是 PAUSED");
                assertEquals("对称并发", r.reason(), "所有成功响应的 reason 必须相同");
                assertEquals(first.version(), r.version(), "所有成功响应的 version 必须相同");
            }
        }

        // All errors must be TASK_IN_PROGRESS
        for (String code : errorCodes) {
            assertEquals("TASK_IN_PROGRESS", code,
                    "竞争请求必须返回 TASK_IN_PROGRESS，实际=" + code);
        }

        // Database: exactly 1 COMPLETED record
        Long totalCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                Long.class, TENANT_A.toString(), storageKey);
        assertEquals(1L, totalCount, "恰好一条幂等记录");

        String finalStatus = seed.queryForObject(
                "SELECT status FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertEquals("COMPLETED", finalStatus, "最终状态必须是 COMPLETED");

        // request_hash matches input
        String storedHash = seed.queryForObject(
                "SELECT request_hash FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertEquals(requestHash, storedHash, "request_hash 必须与输入一致");

        // response is non-null and deserializable
        String responseJson = seed.queryForObject(
                "SELECT response::text FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertNotNull(responseJson, "response 不能为 null");
        assertTrue(responseJson.contains("对称并发"), "response 必须包含 supplier 的 reason");
        assertTrue(responseJson.contains("\"state\""), "response 必须包含 state");

        // No RUNNING residual
        Long runningCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND key=? AND status='RUNNING'",
                Long.class, TENANT_A.toString(), storageKey);
        assertEquals(0L, runningCount, "不得有 RUNNING 残留");
    }

    private String computeStorageKey(String rawKey) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "agent-control:pause:" + java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
