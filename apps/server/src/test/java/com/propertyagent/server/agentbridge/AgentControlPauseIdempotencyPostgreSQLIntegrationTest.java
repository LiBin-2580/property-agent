package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.agentbridge.application.AgentControlPauseIdempotencyService;
import com.propertyagent.server.agentbridge.application.IdempotencyStateException;
import com.propertyagent.server.agentbridge.repository.AgentIdempotencyMapper;
import com.propertyagent.server.shared.BusinessException;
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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AgentControlPauseIdempotencyService 真实 PostgreSQL 集成测试。
 *
 * <p>使用真实 Mapper + 数据库，不 mock AgentIdempotencyMapper。
 * 覆盖原子 claim、过期重领、并发、异常清理和损坏响应。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@org.springframework.transaction.annotation.Transactional
class AgentControlPauseIdempotencyPostgreSQLIntegrationTest {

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
    private AgentControlPauseIdempotencyService pauseIdempotencyService;

    @Autowired
    private AgentIdempotencyMapper idempotencyMapper;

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
        seed.execute("TRUNCATE TABLE audit_event CASCADE");

        // Set SecurityContext for TenantSqlInterceptor
        var auth = new UsernamePasswordAuthenticationToken("test-user", null, List.of());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    // Note: concurrentSameKey test lives in AgentControlManagementIntegrationTest
    // (uses MockMvc + real HTTP, avoids RLS cross-connection pool issues)

    @Test
    void expiredRunningKey_canBeClaimed() {
        String rawKey = "expired-running-" + UUID.randomUUID();
        String storageKey = computeStorageKey(rawKey);
        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(
                "AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "过期重试");

        // 插入已过期 RUNNING
        seed.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at)"
                + " VALUES(?::uuid,?,?,'RUNNING',NOW()-INTERVAL '2 days',NOW()-INTERVAL '1 hour')",
                TENANT_A.toString(), storageKey, requestHash);

        // 应可被重新 claim
        AgentControlManagementService.AgentControlResponse result =
                pauseIdempotencyService.execute(TENANT_A, rawKey, requestHash, () ->
                        new AgentControlManagementService.AgentControlResponse(
                                UUID.randomUUID(), "AGENT", AgentScopeConstants.CUSTOMER_SERVICE,
                                "客服 Agent", "PAUSED", "过期重试",
                                "admin", java.time.Instant.now(), "0"));

        assertNotNull(result, "过期 RUNNING 应可被重新 claim");
        assertEquals("PAUSED", result.state());
    }

    @Test
    void expiredCompletedKey_canBeClaimed() {
        String rawKey = "expired-completed-" + UUID.randomUUID();
        String storageKey = computeStorageKey(rawKey);
        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(
                "AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "过期完成");

        // 插入已过期 COMPLETED
        seed.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,response,created_at,expires_at)"
                + " VALUES(?::uuid,?,?,'COMPLETED','{\"state\":\"OLD\"}'::jsonb,NOW()-INTERVAL '2 days',NOW()-INTERVAL '1 hour')",
                TENANT_A.toString(), storageKey, requestHash);

        // 应可被重新 claim
        AgentControlManagementService.AgentControlResponse result =
                pauseIdempotencyService.execute(TENANT_A, rawKey, requestHash, () ->
                        new AgentControlManagementService.AgentControlResponse(
                                UUID.randomUUID(), "AGENT", AgentScopeConstants.CUSTOMER_SERVICE,
                                "客服 Agent", "PAUSED", "过期完成",
                                "admin", java.time.Instant.now(), "0"));

        assertNotNull(result, "过期 COMPLETED 应可被重新 claim");
    }

    @Test
    void businessFailure_removesRunningClaim() {
        String rawKey = "biz-fail-" + UUID.randomUUID();
        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(
                "AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "业务失败");

        assertThrows(BusinessException.class, () ->
                pauseIdempotencyService.execute(TENANT_A, rawKey, requestHash, () -> {
                    throw new BusinessException("NOT_FOUND",
                            org.springframework.http.HttpStatus.NOT_FOUND, "测试");
                }));

        String storageKey = computeStorageKey(rawKey);
        Long runningCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND key=? AND status='RUNNING'",
                Long.class, TENANT_A.toString(), storageKey);
        assertEquals(0L, runningCount, "BusinessException 后 RUNNING 应被清理");
    }

    @Test
    void systemFailure_removesRunningClaim() {
        String rawKey = "sys-fail-" + UUID.randomUUID();
        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(
                "AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "系统失败");

        assertThrows(RuntimeException.class, () ->
                pauseIdempotencyService.execute(TENANT_A, rawKey, requestHash, () -> {
                    throw new RuntimeException("system error");
                }));

        String storageKey = computeStorageKey(rawKey);
        Long runningCount = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid AND key=? AND status='RUNNING'",
                Long.class, TENANT_A.toString(), storageKey);
        assertEquals(0L, runningCount, "RuntimeException 后 RUNNING 应被清理");
    }

    @Test
    void corruptedResponse_failsExplicitly() {
        String rawKey = "corrupted-" + UUID.randomUUID();
        String storageKey = computeStorageKey(rawKey);
        String requestHash = AgentControlPauseIdempotencyService.generateRequestHash(
                "AGENT", AgentScopeConstants.CUSTOMER_SERVICE, "损坏");

        // 插入 null response（COMPLETED 但无快照）
        seed.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at)"
                + " VALUES(?::uuid,?,?,'COMPLETED',NOW(),NOW()+INTERVAL '24 hours')",
                TENANT_A.toString(), storageKey, requestHash);

        assertThrows(IdempotencyStateException.class, () ->
                pauseIdempotencyService.execute(TENANT_A, rawKey, requestHash, () -> {
                    throw new RuntimeException("should not execute");
                }), "null 响应快照必须抛 IdempotencyStateException");
    }

    // ==================== Helpers ====================

    private String computeStorageKey(String rawKey) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "agent-control:pause:" + java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
