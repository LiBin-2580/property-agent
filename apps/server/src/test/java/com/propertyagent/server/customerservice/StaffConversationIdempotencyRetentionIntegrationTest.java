package com.propertyagent.server.customerservice;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.propertyagent.server.PropertyAgentServerApplication;
import io.minio.MinioClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 23.b 清理调度/物理删除专项：全部断言在一次性 PostgreSQL 18.4 容器上执行。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = PropertyAgentServerApplication.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StaffConversationIdempotencyRetentionIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_COMMUNITY = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID ACTOR = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final String PREFIX = "createStaffConversation:v1:";
    private static final String WORK_ORDER_PREFIX = "createWorkOrderFromConversation:v1:";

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
        registry.add("app.seed.tenant-id", TENANT::toString);
        registry.add("app.seed.community-id", COMMUNITY::toString);
        registry.add("app.customerservice.idempotency-cleanup.fixed-rate-ms", () -> "100");
    }

    @Autowired
    private ScheduledTaskHolder scheduledTaskHolder;

    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void clearIdempotencyRecords() {
        seedJdbc.execute("TRUNCATE TABLE idempotency_record CASCADE");
    }

    @AfterEach
    void removeFailureTrigger() {
        seedJdbc.execute("DROP TRIGGER IF EXISTS test_23b_retention_delete_failure ON idempotency_record");
        seedJdbc.execute("DROP FUNCTION IF EXISTS test_23b_retention_delete_failure_fn()");
    }

    @Test
    void r1_scheduledTaskPhysicallyDeletesExpiredSnapshotWithoutLaterRequest() throws Exception {
        assertTrue(scheduledTaskHolder.getScheduledTasks().size() > 0, "Spring 容器必须实际注册调度任务");
        TestLogCapture capture = captureLogs();
        String key = physicalKey(1);
        try {
            insertRecord(key, "COMPLETED", envelope(COMMUNITY), "-1 minute");
            awaitRowCount("key=?", 0, key, Duration.ofSeconds(20));
            assertTrue(capture.messages().stream().anyMatch(message -> message.contains("deletedRows=1")),
                    "周期调度日志必须记录实际删除行数");
            assertFalse(capture.messages().stream().anyMatch(message -> message.contains(key)),
                    "清理日志不得包含物理 Key 或响应快照");
        } finally {
            capture.close();
        }
    }

    @Test
    void r2_expiresAtEqualityIsExpiredByDatabaseTime() throws Exception {
        String key = physicalKey(2);
        Boolean equalAtInsert = seedJdbc.queryForObject("INSERT INTO idempotency_record "
                        + "(tenant_id,key,request_hash,response,status,created_at,expires_at) "
                        + "VALUES (?, ?, repeat('c',64), ?::jsonb, 'COMPLETED', "
                        + "statement_timestamp()-INTERVAL '25 hours', statement_timestamp()) "
                        + "RETURNING expires_at<=statement_timestamp()",
                Boolean.class, TENANT, key, envelope(COMMUNITY));
        assertEquals(Boolean.TRUE, equalAtInsert, "数据库 expires_at 等值按已过期处理");
        awaitRowCount("key=?", 0, key, Duration.ofSeconds(20));
    }

    @Test
    void r3_schedulerPreservesOtherWritersMalformedEnvelopesRunningAndUnexpiredRows() throws Exception {
        String wrongCommunity = physicalKey(10);
        String malformed = physicalKey(11);
        String running = physicalKey(12);
        String unexpired = physicalKey(13);
        String otherWriter = "createStaffMessage:v1:" + "a".repeat(64);
        insertRecord(wrongCommunity, "COMPLETED", envelope(OTHER_COMMUNITY), "-1 minute");
        insertRecord(malformed, "COMPLETED", "{\"schemaVersion\":7,\"operationId\":\"wrong\"}", "-1 minute");
        insertRecord(running, "RUNNING", envelope(COMMUNITY), "-1 minute");
        insertRecord(unexpired, "COMPLETED", envelope(COMMUNITY), "+1 hour");
        insertRecord(otherWriter, "COMPLETED", envelope(COMMUNITY), "-1 minute");

        Thread.sleep(700);
        assertEquals(5, countAllRows());
        assertEquals(1, countByKey(wrongCommunity));
        assertEquals(1, countByKey(malformed));
        assertEquals(1, countByKey(running));
        assertEquals(1, countByKey(unexpired));
        assertEquals(1, countByKey(otherWriter));
    }

    @Test
    void r3b_validSnapshotForAnotherCommunityIsPreservedWithoutMalformedAlert() throws Exception {
        String key = physicalKey(14);
        String malformedTargetKey = physicalKey(15);
        TestLogCapture capture = captureLogs();
        try {
            insertRecord(key, "COMPLETED", envelope(OTHER_COMMUNITY), "-1 minute");
            insertRecord(malformedTargetKey, "COMPLETED",
                    "{\"schemaVersion\":7,\"operationId\":\"wrong\",\"communityId\":\""
                            + COMMUNITY + "\"}", "-1 minute");
            Thread.sleep(700);

            assertEquals(1, countByKey(key), "当前单社区清理范围不得删除其他社区的合法快照");
            assertEquals(1, countByKey(malformedTargetKey), "当前社区的畸形快照必须保留待处理");
            assertTrue(capture.messages().stream().anyMatch(
                            message -> message.contains("status=malformed_envelope affectedRows=1")),
                    "当前社区真正畸形的 envelope 仍应告警");
            assertFalse(capture.messages().stream().anyMatch(
                            message -> message.contains("status=malformed_envelope affectedRows=2")),
                    "另一社区结构合法的 envelope 不得增加当前社区畸形计数");
        } finally {
            capture.close();
        }
    }

    @Test
    void r4_skipLockedCleanupDoesNotWaitForAConcurrentSnapshotLock() throws Exception {
        String lockedKey = physicalKey(20);
        // 先锁住尚未过期的候选，再让它过期，避免调度器在测试建立锁之前抢先清理。
        insertRecord(lockedKey, "COMPLETED", envelope(COMMUNITY), "+1 second");
        insertRecord(physicalKey(21), "COMPLETED", envelope(COMMUNITY), "-1 minute");
        insertRecord(physicalKey(22), "COMPLETED", envelope(COMMUNITY), "-1 minute");
        try (var connection = java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(
                    "SELECT key FROM idempotency_record WHERE tenant_id=? AND key=? FOR UPDATE")) {
                statement.setObject(1, TENANT);
                statement.setString(2, lockedKey);
                statement.executeQuery().close();
            }
            try {
                Thread.sleep(1300);
                awaitRowCount("key<>? AND key LIKE '" + PREFIX + "%'", 0, lockedKey, Duration.ofSeconds(20));
                assertEquals(1, countByKey(lockedKey), "被并发锁住的行不能被其他清理任务误删");
            } finally {
                connection.commit();
            }
        }
        awaitRowCount("key LIKE '" + PREFIX + "%'", 0, null, Duration.ofSeconds(20));
    }

    @Test
    void r4b_reclaimCommittedAfterCleanupSkipsLockedCandidatePreservesFreshSnapshot() throws Exception {
        String key = physicalKey(23);
        insertRecord(key, "COMPLETED", envelope(COMMUNITY), "+1 second");
        try (var connection = java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(
                    "SELECT key FROM idempotency_record WHERE tenant_id=? AND key=? FOR UPDATE")) {
                statement.setObject(1, TENANT);
                statement.setString(2, key);
                statement.executeQuery().close();
            }
            try {
                Thread.sleep(1300);
                assertEquals(1, countByKey(key), "被锁候选在并发事务结束前须由 SKIP LOCKED 保留");
                try (var update = connection.prepareStatement("UPDATE idempotency_record SET "
                        + "request_hash=repeat('d',64),response=?::jsonb,status='COMPLETED',"
                        + "created_at=statement_timestamp(),expires_at=statement_timestamp()+INTERVAL '24 hours' "
                        + "WHERE tenant_id=? AND key=?")) {
                    update.setString(1, envelope(COMMUNITY));
                    update.setObject(2, TENANT);
                    update.setString(3, key);
                    assertEquals(1, update.executeUpdate());
                }
            } finally {
                connection.commit();
            }
        }
        assertEquals(1, countByKey(key), "清理跳过后已完成的 24 小时新快照不得误删");
        assertEquals("d".repeat(64), seedJdbc.queryForObject(
                "SELECT request_hash FROM idempotency_record WHERE tenant_id=? AND key=?",
                String.class, TENANT, key));
        assertEquals(0, countEligible());
    }

    @Test
    void r5_backlogExceedingOneBatchIsDrainedWithinFiveMinutesAndRaisesTargetAlert() throws Exception {
        TestLogCapture capture = captureLogs();
        try {
            insertEligibleBatch(5001, "6 minutes");
            Instant deadline = Instant.now().plus(Duration.ofMinutes(5));
            while (Instant.now().isBefore(deadline) && countEligible() > 0) {
                Thread.sleep(50);
            }
            assertEquals(0, countEligible(), "5001 行过期积压应在 5 分钟在线数据库目标内消化");
            List<String> messages = capture.messages();
            assertTrue(messages.stream().anyMatch(message -> message.contains("deletedRows=1000")),
                    "实际清理批次上限应为 1000 行");
            assertTrue(messages.stream().anyMatch(message -> message.contains("online_cleanup_target_exceeded")),
                    "超过 5 分钟的过期积压必须告警");
            assertFalse(messages.stream().anyMatch(message -> message.contains(PREFIX)),
                    "积压告警不得输出 Key 前缀或快照内容");
        } finally {
            capture.close();
        }
    }

    @Test
    void r6_schedulerFailureAlertsSafelyAndAutomaticallyRecoversAfterDatabaseRepair() throws Exception {
        String key = physicalKey(30);
        TestLogCapture capture = captureLogs();
        // 先让触发器安装完成，再让目标记录过期，避免 100ms 调度器在插入与装触发器之间抢先删除。
        insertRecord(key, "COMPLETED", envelope(COMMUNITY), "+5 seconds");
        installDeleteFailureTrigger(key);
        try {
            awaitLog(capture, "status=failed", Duration.ofSeconds(20));
            assertEquals(1, countByKey(key), "失败事务必须回滚，快照暂时保留");
            assertFalse(capture.messages().stream().anyMatch(message -> message.contains(key)),
                    "故障告警不得包含 Key 或响应内容");
            seedJdbc.execute("DROP TRIGGER test_23b_retention_delete_failure ON idempotency_record");
            seedJdbc.execute("DROP FUNCTION test_23b_retention_delete_failure_fn()");
            awaitRowCount("key=?", 0, key, Duration.ofSeconds(20));
            assertTrue(capture.messages().stream().anyMatch(message -> message.contains("deletedRows=1")),
                    "调度任务应在恢复后自行重试并物理删除");
        } finally {
            capture.close();
        }
    }

    @Test
    void r7_conversationWorkOrderCleanupDeletesOnlyItsOwnNamespace() throws Exception {
        TestLogCapture capture = captureLogs();
        String staffKey = physicalKey(31);
        String workOrderKey = WORK_ORDER_PREFIX + String.format("%064x", 32);
        insertRecord(staffKey, "COMPLETED", envelope(OTHER_COMMUNITY), "-1 minute");
        insertConversationWorkOrderRecord(workOrderKey);
        try {
            awaitRowCount("key=?", 0, workOrderKey, Duration.ofSeconds(20));
            assertEquals(1, countByKey(staffKey),
                    "23.c 的 99 字符清理不得删除 23.b 的 91 字符幂等记录");
            assertTrue(capture.messages().stream().anyMatch(message ->
                            message.contains("conversation_work_order_snapshot_cleanup")
                                    && message.contains("deletedRows=1")),
                    "23.c 调度应报告只删除本命名空间记录");
        } finally {
            capture.close();
        }
    }

    private void insertConversationWorkOrderRecord(String key) {
        String response = "{\"schemaVersion\":1,\"operationId\":\"createWorkOrderFromConversation\","
                + "\"tenantId\":\"" + TENANT + "\",\"communityId\":\"" + COMMUNITY + "\","
                + "\"actorId\":\"" + ACTOR + "\",\"conversationId\":\"" + ACTOR + "\","
                + "\"sourceMessageId\":\"" + ACTOR + "\",\"workOrderId\":\"" + ACTOR + "\","
                + "\"response\":{\"id\":\"" + ACTOR + "\"}}";
        seedJdbc.update("INSERT INTO idempotency_record (tenant_id,key,request_hash,response,status,created_at,expires_at) "
                        + "VALUES (?,?,repeat('e',64),?::jsonb,'COMPLETED',"
                        + "statement_timestamp()-INTERVAL '25 hours',statement_timestamp()-INTERVAL '1 minute')",
                TENANT, key, response);
    }

    private void insertEligibleBatch(int count, String expiryAge) {
        seedJdbc.update("INSERT INTO idempotency_record (tenant_id,key,request_hash,response,status,created_at,expires_at) "
                + "SELECT ?, '" + PREFIX + "' || lpad(to_hex(n),64,'0'), repeat('a',64), "
                + "jsonb_build_object('schemaVersion',1,'operationId','createStaffConversation',"
                + "'communityId',?::text,'actorId',?::text,'conversationId',?::text), 'COMPLETED', "
                + "statement_timestamp()-INTERVAL '25 hours', statement_timestamp()-CAST(? AS interval) "
                + "FROM generate_series(1,?) n", TENANT, COMMUNITY, ACTOR, ACTOR, expiryAge, count);
    }

    private void insertRecord(String key, String status, String json, String expiryOffset) {
        seedJdbc.update("INSERT INTO idempotency_record (tenant_id,key,request_hash,response,status,created_at,expires_at) "
                        + "VALUES (?,?,repeat('b',64),?::jsonb,?,statement_timestamp()-INTERVAL '25 hours',"
                        + "statement_timestamp()+CAST(? AS interval))",
                TENANT, key, json, status, expiryOffset);
    }

    private String envelope(UUID communityId) {
        return "{\"schemaVersion\":1,\"operationId\":\"createStaffConversation\","
                + "\"communityId\":\"" + communityId + "\",\"actorId\":\"" + ACTOR
                + "\",\"conversationId\":\"" + ACTOR + "\"}";
    }

    private String physicalKey(int index) {
        return PREFIX + String.format("%064x", index);
    }

    private int countAllRows() {
        return seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record", Integer.class);
    }

    private int countByKey(String key) {
        return seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                Integer.class, TENANT, key);
    }

    private int countEligible() {
        return seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record WHERE tenant_id=? "
                        + "AND status='COMPLETED' AND expires_at<=statement_timestamp() "
                        + "AND char_length(key)=91 AND key LIKE ? AND response->>'communityId'=?",
                Integer.class, TENANT, PREFIX + "%", COMMUNITY.toString());
    }

    private void awaitRowCount(String predicate, int expected, Object argument, Duration timeout)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            int actual = argument == null
                    ? seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record WHERE " + predicate,
                    Integer.class)
                    : seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record WHERE " + predicate,
                    Integer.class, argument);
            if (actual == expected) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("等待响应快照行数失败，期望=" + expected + "，实际=" + countAllRows());
    }

    private void installDeleteFailureTrigger(String key) {
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23b_retention_delete_failure_fn() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN IF OLD.key='" + key + "' THEN "
                + "RAISE EXCEPTION 'forced retention failure'; END IF; RETURN OLD; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23b_retention_delete_failure BEFORE DELETE ON idempotency_record "
                + "FOR EACH ROW EXECUTE FUNCTION test_23b_retention_delete_failure_fn()");
    }

    private TestLogCapture captureLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(
                "com.propertyagent.server.customerservice.application.StaffConversationIdempotencyRetentionScheduler");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        // The scheduler can append while the test is inspecting a snapshot.
        appender.list = new CopyOnWriteArrayList<>();
        appender.start();
        logger.addAppender(appender);
        return new TestLogCapture(logger, appender);
    }

    private void awaitLog(TestLogCapture capture, String expected, Duration timeout) throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (capture.messages().stream().anyMatch(message -> message.contains(expected))) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("未观察到调度日志：" + expected);
    }

    private record TestLogCapture(Logger logger, ListAppender<ILoggingEvent> appender) implements AutoCloseable {
        List<String> messages() {
            return appender.list.stream().map(event -> event.getFormattedMessage()).toList();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
