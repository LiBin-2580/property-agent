package com.propertyagent.server.workflow;

import com.propertyagent.server.operations.api.OwnerNotificationExecutionPort;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(OwnerNotificationWorkerIntegrationTest.FailingExecutionConfig.class)
class OwnerNotificationWorkerIntegrationTest {
    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", TENANT_ID::toString);
        registry.add("app.seed.community-id", COMMUNITY_ID::toString);
        registry.add("app.background-dispatchers.scheduling-enabled", () -> "false");
    }

    @Autowired private WorkerDispatcher dispatcher;
    @Autowired private FailingExecution failingExecution;
    @MockitoBean private MinioClient minioClient;
    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void setUp() {
        seed.execute("TRUNCATE TABLE failed_task, workflow_task, audit_event CASCADE");
        failingExecution.reset();
    }

    @Test
    void exhaustedNotificationTaskInterruptsOnceWithoutRepeatingAfterFinalFailure() {
        UUID batchId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        seed.update("""
                INSERT INTO workflow_task(id,tenant_id,community_id,type,payload,payload_version,business_key,
                    status,attempts,max_attempts,available_at,correlation_id,created_at,updated_at)
                VALUES(?,?,?,'owner_notification_batch',?::jsonb,'v1',?,'PENDING',0,3,
                    NOW() - INTERVAL '1 minute',?,NOW(),NOW())
                """, taskId, TENANT_ID, COMMUNITY_ID,
                "{\"schemaVersion\":\"v1\",\"batchId\":\"" + batchId + "\"}",
                "on-" + batchId, "on-" + taskId);

        dispatcher.poll();
        makeAvailable(taskId);
        dispatcher.poll();
        makeAvailable(taskId);
        dispatcher.poll();

        assertEquals("FAILED", workflowStatus(taskId));
        assertEquals(3, workflowAttempts(taskId));
        assertEquals(3, failingExecution.processCalls.get());
        assertEquals(1, failingExecution.interruptCalls.get());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM failed_task", Integer.class));

        dispatcher.poll();
        assertEquals(3, failingExecution.processCalls.get(), "终态补记不能重新执行公告逐项处理");
        assertEquals(1, failingExecution.interruptCalls.get(), "中断回执只记一次");
    }

    private void makeAvailable(UUID taskId) {
        seed.update("UPDATE workflow_task SET available_at=NOW() - INTERVAL '1 minute' WHERE id=?", taskId);
    }

    private String workflowStatus(UUID id) {
        return seed.queryForObject("SELECT status FROM workflow_task WHERE id=?", String.class, id);
    }

    private int workflowAttempts(UUID id) {
        return seed.queryForObject("SELECT attempts FROM workflow_task WHERE id=?", Integer.class, id);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailingExecutionConfig {
        @Bean
        @Primary
        FailingExecution c09FailingExecutionPort() { return new FailingExecution(); }
    }

    static final class FailingExecution implements OwnerNotificationExecutionPort {
        private final AtomicInteger processCalls = new AtomicInteger();
        private final AtomicInteger interruptCalls = new AtomicInteger();

        @Override
        public void process(UUID tenantId, UUID communityId, UUID batchId) {
            processCalls.incrementAndGet();
            throw new IllegalStateException("simulated temporary infrastructure failure");
        }

        @Override public boolean completed(UUID tenantId, UUID communityId, UUID batchId) { return false; }
        @Override public void interrupt(UUID tenantId, UUID communityId, UUID batchId) {
            interruptCalls.incrementAndGet();
        }

        void reset() { processCalls.set(0); interruptCalls.set(0); }
    }
}
