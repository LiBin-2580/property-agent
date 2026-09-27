package com.propertyagent.server.workflow;

import com.propertyagent.server.workflow.api.TaskHandler;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(WorkerFailedTaskLifecycleIntegrationTest.FailingHandlerConfig.class)
class WorkerFailedTaskLifecycleIntegrationTest {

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

    @Autowired
    private WorkerDispatcher dispatcher;

    @Autowired
    private ControllableFailingHandler failingHandler;

    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void setUp() {
        seed.execute("TRUNCATE TABLE failed_task, workflow_task, audit_event CASCADE");
        failingHandler.reset();
    }

    @Test
    void ordinaryTaskRegistersFailedTaskOnlyAfterAutomaticRetriesAreExhausted() {
        UUID taskId = insertWorkflowTask(0, 2);

        dispatcher.poll();

        assertEquals("RETRY_WAIT", workflowStatus(taskId));
        assertEquals(1, workflowAttempts(taskId));
        assertEquals(0, failedTaskCount());

        makeAvailable(taskId);
        dispatcher.poll();

        assertEquals("FAILED", workflowStatus(taskId));
        assertEquals(2, workflowAttempts(taskId));
        var failed = seed.queryForMap(
                "SELECT attempts,max_attempts,retryable FROM failed_task WHERE source_id=?", taskId);
        assertEquals(2, ((Number) failed.get("attempts")).intValue());
        assertEquals(2, ((Number) failed.get("max_attempts")).intValue());
        assertEquals(Boolean.FALSE, failed.get("retryable"));
        assertEquals(1, failedTaskCount());
    }

    @Test
    void retryTaskWritesBackOriginalOnlyAfterItsAutomaticRetriesAreExhausted() {
        UUID retryTaskId = insertWorkflowTask(0, 2);
        UUID failedTaskId = UUID.randomUUID();
        seed.update("""
                INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,
                    status,attempts,max_attempts,retryable,retry_task_id,version,created_at,updated_at)
                VALUES(?,?,?,?,?,'m8_test_failure','OPERATIONS','RETRY_SUBMITTED',1,10,true,?,1,NOW(),NOW())
                """, failedTaskId, TENANT_ID, COMMUNITY_ID, UUID.randomUUID(), "WORKFLOW_TASK", retryTaskId);

        dispatcher.poll();

        assertEquals("RETRY_WAIT", workflowStatus(retryTaskId));
        assertEquals("RETRY_SUBMITTED", failedTaskStatus(failedTaskId));
        assertEquals(1, failedTaskCount());

        makeAvailable(retryTaskId);
        dispatcher.poll();

        assertEquals("FAILED", workflowStatus(retryTaskId));
        var failed = seed.queryForMap(
                "SELECT status,attempts,retry_task_id,last_error_code FROM failed_task WHERE id=?", failedTaskId);
        assertEquals("FAILED", failed.get("status"));
        assertEquals(2, ((Number) failed.get("attempts")).intValue());
        assertEquals(retryTaskId, failed.get("retry_task_id"));
        assertEquals("RETRY_WORKFLOW_TASK_FAILED", failed.get("last_error_code"));
        assertEquals(1, failedTaskCount());
    }

    @Test
    void lateSuccessCannotRecoverFailedTaskAfterExpiredLeaseWasReclaimed() throws Exception {
        UUID retryTaskId = insertWorkflowTask(0, 3);
        UUID failedTaskId = UUID.randomUUID();
        seed.update("""
                INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,
                    status,attempts,max_attempts,retryable,retry_task_id,version,created_at,updated_at)
                VALUES(?,?,?,?,?,'m8_test_failure','OPERATIONS','RETRY_SUBMITTED',1,10,true,?,1,NOW(),NOW())
                """, failedTaskId, TENANT_ID, COMMUNITY_ID, UUID.randomUUID(), "WORKFLOW_TASK", retryTaskId);
        failingHandler.prepareLateSuccessRace();

        Thread firstWorker = new Thread(dispatcher::poll);
        firstWorker.start();
        assertTrue(failingHandler.awaitFirstInvocation(), "第一个 Worker 必须进入 handler");

        seed.update("UPDATE workflow_task SET lease_until=NOW() - INTERVAL '1 minute' WHERE id=?", retryTaskId);
        dispatcher.poll();
        assertEquals("RETRY_WAIT", workflowStatus(retryTaskId));
        assertEquals("RETRY_SUBMITTED", failedTaskStatus(failedTaskId));

        failingHandler.releaseFirstInvocation();
        firstWorker.join(10_000);
        assertTrue(!firstWorker.isAlive(), "迟到 Worker 必须完成");
        assertEquals("RETRY_WAIT", workflowStatus(retryTaskId));
        assertEquals("RETRY_SUBMITTED", failedTaskStatus(failedTaskId),
                "迟到成功不得把仍在自动重试的 FailedTask 写成 RECOVERED");
    }

    private UUID insertWorkflowTask(int attempts, int maxAttempts) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO workflow_task(id,tenant_id,community_id,type,payload,payload_version,business_key,
                    status,attempts,max_attempts,available_at,correlation_id,created_at,updated_at)
                VALUES(?,?,?,'m8_test_failure','{}'::jsonb,'v1',?,'PENDING',?,?,
                    NOW() - INTERVAL '1 minute',?,NOW(),NOW())
                """, id, TENANT_ID, COMMUNITY_ID, "m8-worker-" + id,
                attempts, maxAttempts, "worker-correlation-" + id);
        return id;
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

    private String failedTaskStatus(UUID id) {
        return seed.queryForObject("SELECT status FROM failed_task WHERE id=?", String.class, id);
    }

    private int failedTaskCount() {
        return seed.queryForObject("SELECT count(*) FROM failed_task", Integer.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailingHandlerConfig {
        @Bean
        ControllableFailingHandler m8FailingTaskHandler() {
            return new ControllableFailingHandler();
        }
    }

    static final class ControllableFailingHandler implements TaskHandler {
        private final AtomicInteger invocations = new AtomicInteger();
        private volatile boolean lateSuccessRace;
        private volatile CountDownLatch firstStarted = new CountDownLatch(1);
        private volatile CountDownLatch releaseFirst = new CountDownLatch(1);

        @Override
        public String type() {
            return "m8_test_failure";
        }

        @Override
        public void handle(String payloadJson) {
            int invocation = invocations.incrementAndGet();
            if (lateSuccessRace && invocation == 1) {
                firstStarted.countDown();
                try {
                    if (!releaseFirst.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("timed out waiting for reclaimed execution");
                    }
                    return;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", ex);
                }
            }
            throw new IllegalStateException("expected test failure");
        }

        void reset() {
            invocations.set(0);
            lateSuccessRace = false;
            firstStarted = new CountDownLatch(1);
            releaseFirst = new CountDownLatch(1);
        }

        void prepareLateSuccessRace() {
            lateSuccessRace = true;
        }

        boolean awaitFirstInvocation() throws InterruptedException {
            return firstStarted.await(10, TimeUnit.SECONDS);
        }

        void releaseFirstInvocation() {
            releaseFirst.countDown();
        }
    }
}
