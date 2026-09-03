package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.agentbridge.application.AgentControlPauseIdempotencyService;
import com.propertyagent.server.agentbridge.repository.AgentIdempotencyMapper;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 同一幂等键并发测试（独立非事务 Testcontainers 类）。
 *
 * <p>使用 @MockitoSpyBean 控制 atomicClaim 行为，避免 RLS 跨连接池问题。
 * 验证：同一 key 并发时 supplier 恰好执行一次，其他请求获得类型安全重放。</p>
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

    @MockitoSpyBean
    private AgentIdempotencyMapper idempotencyMapper;

    @Autowired
    private AgentControlPauseIdempotencyService pauseIdempotencyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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

        jdbcTemplate.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', false)");
        jdbcTemplate.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', false)");
    }

    @Test
    void sameKeySamePayload_concurrent_executesSupplierOnce() throws Exception {
        String rawKey = "concurrent-same-key-" + UUID.randomUUID();
        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(
                "AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "同key并发");

        // Mock atomicClaim: first call returns 1 (claim succeeds), rest return 0
        AtomicBoolean claimed = new AtomicBoolean(false);
        doAnswer(invocation -> claimed.compareAndSet(false, true) ? 1 : 0)
                .when(idempotencyMapper).atomicClaim(anyString(), anyString(), anyString());

        // Mock findListByKey: after claim, return RUNNING record for other threads
        String storageKey = computeStorageKey(rawKey);
        doAnswer(invocation -> {
            if (claimed.get()) {
                var record = new java.util.HashMap<String, Object>();
                record.put("status", "RUNNING");
                record.put("request_hash", requestHash);
                record.put("response", null);
                record.put("tenant_id", TENANT_A.toString());
                record.put("key", storageKey);
                return List.of(record);
            }
            return List.of();
        }).when(idempotencyMapper).findListByKey(anyString(), eq(storageKey));

        // Mock complete to return 1
        doAnswer(invocation -> 1)
                .when(idempotencyMapper).complete(anyString(), eq(storageKey), eq(requestHash), anyString());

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
                            var result = pauseIdempotencyService.execute(
                                    TENANT_A, rawKey, requestHash, () -> {
                                        supplierCount.incrementAndGet();
                                        return new AgentControlManagementService.AgentControlResponse(
                                                UUID.randomUUID(), "AGENT",
                                                AgentScopeConstants.CUSTOMER_SERVICE,
                                                "客服 Agent", "PAUSED", "同key并发",
                                                "admin", java.time.Instant.now(), "0");
                                    });
                            resultStates.add(result.state());
                        } catch (com.propertyagent.server.shared.BusinessException e) {
                            errorCodes.add(e.getCode());
                        } catch (Exception e) {
                            errorCodes.add(e.getClass().getSimpleName());
                        } finally {
                            TenantContext.clear();
                            SecurityContextHolder.clearContext();
                        }
                    })).toList();
            for (var f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        // All threads must have a result or error
        assertEquals(threads, resultStates.size() + errorCodes.size(),
                "所有线程必须有明确结果");

        // Supplier must execute exactly once (only the claiming thread)
        assertEquals(1, supplierCount.get(),
                "supplier 必须恰好执行一次，实际=" + supplierCount.get());

        // The claiming thread gets PAUSED
        assertTrue(resultStates.contains("PAUSED"), "成功响应必须包含 PAUSED");

        // Other threads get TASK_IN_PROGRESS
        for (String code : errorCodes) {
            assertEquals("TASK_IN_PROGRESS", code,
                    "竞争请求必须返回 TASK_IN_PROGRESS，实际=" + code);
        }
    }

    private String computeStorageKey(String rawKey) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "agent-control:pause:" + java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
