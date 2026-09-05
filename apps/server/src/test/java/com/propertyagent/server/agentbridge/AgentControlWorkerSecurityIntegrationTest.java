package com.propertyagent.server.agentbridge;

import com.propertyagent.server.shared.ServiceAuthSigner;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-SEC-007: Worker/后台任务入口越权。
 *
 * <p>证明 service identity（HMAC 认证）不能调用人工 AgentControl 的 pause/resume 端点。
 * 合法 HMAC 签名但无内部用户会话（ROLE-001/002/003）时，必须返回 403 且不产生任何副作用。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AgentControlWorkerSecurityIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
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
    private MockMvc mockMvc;

    @Autowired
    private ServiceAuthSigner serviceAuthSigner;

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
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
    }

    // ==================== 1. Worker HMAC pause → 403, no side effects ====================

    @Test
    void workerIdentity_pauseAgentControl_returns403_noSideEffects() throws Exception {
        Long controlBefore = countAgentControl();
        Long auditBefore = countAudit();
        Long idemBefore = countIdempotency();

        String body = "{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE
                + "\",\"reason\":\"Worker pause attempt\"}";
        String path = "/api/v1/agent-controls/pause";
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bodyBytes);

        mockMvc.perform(post(path)
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .header("Idempotency-Key", "worker-pause-" + UUID.randomUUID())
                        .contentType("application/json")
                        .content(bodyBytes))
                .andExpect(status().isForbidden());

        assertEquals(controlBefore, countAgentControl(),
                "Worker HMAC pause 403 不得修改 agent_control");
        assertEquals(auditBefore, countAudit(),
                "Worker HMAC pause 403 不得产生成功审计");
        assertEquals(idemBefore, countIdempotency(),
                "Worker HMAC pause 403 不得产生幂等记录");
    }

    // ==================== 2. Worker HMAC resume → 403, no side effects ====================

    @Test
    void workerIdentity_resumeAgentControl_returns403_noSideEffects() throws Exception {
        Long controlBefore = countAgentControl();
        Long auditBefore = countAudit();
        Long idemBefore = countIdempotency();

        String body = "{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE
                + "\",\"reason\":\"Worker resume attempt\"}";
        String path = "/api/v1/agent-controls/resume";
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bodyBytes);

        mockMvc.perform(post(path)
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .header("If-Match", "0")
                        .contentType("application/json")
                        .content(bodyBytes))
                .andExpect(status().isForbidden());

        assertEquals(controlBefore, countAgentControl(),
                "Worker HMAC resume 403 不得修改 agent_control");
        assertEquals(auditBefore, countAudit(),
                "Worker HMAC resume 403 不得产生成功审计");
        assertEquals(idemBefore, countIdempotency(),
                "Worker HMAC resume 403 不得产生幂等记录");
    }

    // ==================== 3. Retry same key still 403 ====================

    @Test
    void workerIdentity_pauseAgentControl_retrySameKey_stable403() throws Exception {
        String body = "{\"scopeType\":\"AGENT\",\"scopeId\":\""
                + AgentScopeConstants.CUSTOMER_SERVICE
                + "\",\"reason\":\"Worker retry pause\"}";
        String path = "/api/v1/agent-controls/pause";
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bodyBytes);

        // First attempt → 403
        mockMvc.perform(post(path)
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .header("Idempotency-Key", "worker-stable-key")
                        .contentType("application/json")
                        .content(bodyBytes))
                .andExpect(status().isForbidden());

        // Re-sign for the retry (new timestamp/nonce) but reuse the same idempotency key
        Map<String, String> retryHeaders = serviceAuthSigner.sign("POST", path, bodyBytes);

        // Same idempotency key retry → still 403, must not become TASK_IN_PROGRESS
        mockMvc.perform(post(path)
                        .header("X-Service-Id", retryHeaders.get("X-Service-Id"))
                        .header("X-Timestamp", retryHeaders.get("X-Timestamp"))
                        .header("X-Nonce", retryHeaders.get("X-Nonce"))
                        .header("X-Body-Hash", retryHeaders.get("X-Body-Hash"))
                        .header("Authorization", retryHeaders.get("Authorization"))
                        .header("Idempotency-Key", "worker-stable-key")
                        .contentType("application/json")
                        .content(bodyBytes))
                .andExpect(status().isForbidden());
    }

    // ==================== Helpers ====================

    private Long countAgentControl() {
        return seed.queryForObject(
                "SELECT count(*) FROM agent_control WHERE tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
    }

    private Long countAudit() {
        return seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
    }

    private Long countIdempotency() {
        return seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=?::uuid",
                Long.class, TENANT_A.toString());
    }
}
