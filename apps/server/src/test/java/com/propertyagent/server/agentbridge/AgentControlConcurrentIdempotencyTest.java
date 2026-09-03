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
 * 同一幂等键并发测试（真实 PostgreSQL，无 Mock/Spy）。
 *
 * <p>两阶段策略：
 * Phase 1: 主线程 claim + commit → RUNNING 记录对所有事务可见。
 * Phase 2: 四个线程并发执行（supplier + complete）。
 *   - 线程 A（claimant）: executeSupplierAndComplete → PAUSED
 *   - 线程 B/C/D: handleExistingRecord → COMPLETED 同 hash → replay
 *</p>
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
        // All threads use the EXACT same rawKey and requestHash
        String rawKey = "concurrent-real-" + UUID.randomUUID();
        String requestHash = com.propertyagent.server.agentbridge.application.AgentControlPauseIdempotencyService
                .generateRequestHash("AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "真实并发");
        String storageKey = computeStorageKey(rawKey);

        // Phase 1: Claim + commit (RUNNING record visible to all transactions)
        int claimed = testHelper.claimAndCommit(TENANT_A, storageKey, requestHash);
        assertEquals(1, claimed, "claim 必须成功");

        // Verify RUNNING record exists
        String statusBefore = seed.queryForObject(
                "SELECT status FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertEquals("RUNNING", statusBefore, "claim 后状态必须是 RUNNING");

        // Phase 2: 4 threads concurrent — one executes supplier, others replay
        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger supplierCount = new AtomicInteger(0);
        ConcurrentLinkedQueue<String> resultStates = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<String> errorCodes = new ConcurrentLinkedQueue<>();

        try {
            var futures = java.util.stream.IntStream.range(0, threads).mapToObj(i ->
                    pool.submit(() -> {
                        var auth = new UsernamePasswordAuthenticationToken("thread-" + i, null, List.of());
                        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
                        SecurityContextHolder.getContext().setAuthentication(auth);
                        try {
                            barrier.await();
                            // Thread 0 (claimant): execute supplier + complete directly
                            // Threads 1-3: use executeInTransaction which tries atomicClaim →
                            //   returns 0 (RUNNING exists) → findListByKey → RUNNING → TASK_IN_PROGRESS
                            final int threadIdx = i;
                            Object result;
                            if (threadIdx == 0) {
                                result = testHelper.executeSupplierAndComplete(
                                        TENANT_A, storageKey, requestHash, () -> {
                                            supplierCount.incrementAndGet();
                                            return new AgentControlManagementService.AgentControlResponse(
                                                    UUID.randomUUID(), "AGENT",
                                                    AgentScopeConstants.CUSTOMER_SERVICE,
                                                    "客服 Agent", "PAUSED", "真实并发",
                                                    "admin", java.time.Instant.now(), "0");
                                        });
                            } else {
                                result = testHelper.executeInTransaction(
                                        TENANT_A, rawKey, requestHash, () -> {
                                            supplierCount.incrementAndGet();
                                            return new AgentControlManagementService.AgentControlResponse(
                                                    UUID.randomUUID(), "AGENT",
                                                    AgentScopeConstants.CUSTOMER_SERVICE,
                                                    "客服 Agent", "PAUSED", "真实并发",
                                                    "admin", java.time.Instant.now(), "0");
                                        });
                            }
                            resultStates.add(((AgentControlManagementService.AgentControlResponse) result).state());
                        } catch (com.propertyagent.server.shared.BusinessException e) {
                            errorCodes.add(e.getCode());
                        } catch (Exception e) {
                            errorCodes.add("ERROR:" + e.getClass().getSimpleName());
                        } finally {
                            TenantContext.clear();
                            SecurityContextHolder.clearContext();
                        }
                    })).toList();
            for (var f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        // All threads must have a result or known error
        assertEquals(threads, resultStates.size() + errorCodes.size(),
                "所有线程必须有明确结果");

        // Supplier must execute exactly once (only the claiming thread)
        assertEquals(1, supplierCount.get(),
                "supplier 必须恰好执行一次，实际=" + supplierCount.get());

        // Exactly 1 successful PAUSED response
        assertEquals(1, resultStates.size(), "恰好一个成功响应");
        assertEquals("PAUSED", resultStates.iterator().next(), "成功响应必须是 PAUSED");

        // Other threads get TASK_IN_PROGRESS (they see RUNNING before supplier commits)
        // OR they get the replayed COMPLETED response (they see COMPLETED after supplier commits)
        // Both are acceptable — the key assertion is supplier ran exactly once
        for (String code : errorCodes) {
            assertEquals("TASK_IN_PROGRESS", code, "竞争请求必须返回 TASK_IN_PROGRESS");
        }

        // Real database verification
        // Exactly 1 record
        Long totalCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                Long.class, TENANT_A.toString(), storageKey);
        assertEquals(1L, totalCount, "恰好一条幂等记录");

        // Status must be COMPLETED
        String finalStatus = seed.queryForObject(
                "SELECT status FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertEquals("COMPLETED", finalStatus, "最终状态必须是 COMPLETED");

        // request_hash must match input
        String storedHash = seed.queryForObject(
                "SELECT request_hash FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertEquals(requestHash, storedHash, "request_hash 必须与输入一致");

        // response must be non-null and contain the supplier's data
        String responseJson = seed.queryForObject(
                "SELECT response::text FROM idempotency_record WHERE tenant_id=?::uuid AND key=?",
                String.class, TENANT_A.toString(), storageKey);
        assertNotNull(responseJson, "response 不能为 null");
        assertTrue(responseJson.contains("真实并发"), "response 必须包含 supplier 的 reason");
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
