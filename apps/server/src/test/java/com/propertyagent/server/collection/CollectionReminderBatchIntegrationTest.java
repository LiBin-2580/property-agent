package com.propertyagent.server.collection;

import com.propertyagent.server.collection.application.CollectionReminderBatchService;
import com.propertyagent.server.collection.application.CollectionNotificationAdapter;
import com.propertyagent.server.collection.application.CollectionDailyScanServiceImpl;
import com.propertyagent.server.collection.application.CollectionUnitLockService;
import com.propertyagent.server.collection.application.CollectionReminderBatchTaskHandler;
import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.dto.CollectionReminderBatchDtos;
import com.propertyagent.server.approval.application.ApprovalRequestApplicationService;
import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.propertyagent.server.operations.api.AuditEventService;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** 27.d 批量催缴的真实 PostgreSQL 集成验证。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class CollectionReminderBatchIntegrationTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID BUILDING = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID OWNER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID CONTACT = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID FINANCE = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID BILL = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID TASK = UUID.fromString("cccccccc-0001-0000-0000-000000000001");
    private static final UUID BILL_2 = UUID.fromString("99999999-9999-9999-9999-999999999998");
    private static final UUID TASK_2 = UUID.fromString("cccccccc-0002-0000-0000-000000000002");
    private static final UUID BILL_3 = UUID.fromString("99999999-9999-9999-9999-999999999997");
    private static final UUID TASK_3 = UUID.fromString("cccccccc-0003-0000-0000-000000000003");
    private static final UUID BILL_4 = UUID.fromString("99999999-9999-9999-9999-999999999996");
    private static final UUID TASK_4 = UUID.fromString("cccccccc-0004-0000-0000-000000000004");
    private static final UUID CONVERSATION = UUID.fromString("11111111-0001-0000-0000-000000000001");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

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
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Autowired CollectionReminderBatchService batches;
    @Autowired ApprovalRequestApplicationService approvals;
    @Autowired CollectionDailyScanServiceImpl dailyScan;
    @Autowired CollectionBillingQueryService billing;
    @Autowired CollectionReminderBatchTaskHandler handler;
    @MockitoBean MinioClient minioClient;
    @MockitoSpyBean AuditEventService audits;
    @MockitoSpyBean CollectionUnitLockService unitLocks;
    @MockitoSpyBean CollectionNotificationAdapter notificationAdapter;
    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE collection_reminder_batch_item,collection_reminder_batch,audit_event,service_dispute,"
                + "collection_reminder,payment_promise,collection_task,bill,approval_request,message,conversation,"
                + "idempotency_record,property_owner_binding,owner_contact_unit,property_unit,building,owner_account,owner_contact,"
                + "role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        seed.update("DELETE FROM workflow_task WHERE type='collection_reminder_batch'");
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)", FINANCE, TENANT, COMMUNITY, "batch-finance", "财务", "x", "ACTIVE");
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-003')",
                UUID.randomUUID(), FINANCE, TENANT);
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                BUILDING, TENANT, COMMUNITY, "A栋", "A01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, BUILDING, "A-101", 100.0);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                CONTACT, TENANT, COMMUNITY, "张三", "13800000001");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)", OWNER, TENANT, COMMUNITY, CONTACT, "13800000001", "x", "ACTIVE");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,true,?,0)", UUID.randomUUID(), TENANT, COMMUNITY, UNIT, OWNER, LocalDate.of(2026, 1, 1));
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',now(),0)",
                BILL, TENANT, COMMUNITY, UNIT, "BATCH-BILL", "2026-01-01", "2026-01-31", LocalDate.now().minusDays(2));
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0,0)", TASK, TENANT, COMMUNITY, BILL, UNIT, OWNER);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',now(),0)",
                BILL_2, TENANT, COMMUNITY, UNIT, "BATCH-BILL-2", "2026-02-01", "2026-02-28", LocalDate.now().minusDays(2));
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0,0)", TASK_2, TENANT, COMMUNITY, BILL_2, UNIT, OWNER);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',now(),0)",
                BILL_3, TENANT, COMMUNITY, UNIT, "BATCH-BILL-3", "2026-03-01", "2026-03-31", LocalDate.now());
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0,0)", TASK_3, TENANT, COMMUNITY, BILL_3, UNIT, OWNER);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',now(),0)",
                BILL_4, TENANT, COMMUNITY, UNIT, "BATCH-BILL-4", "2026-04-01", "2026-04-30", LocalDate.now().minusDays(2));
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0,0)", TASK_4, TENANT, COMMUNITY, BILL_4, UNIT, OWNER);
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,now(),now())",
                CONVERSATION, TENANT, COMMUNITY, OWNER, UNIT);
        var auth = new UsernamePasswordAuthenticationToken("batch-finance", null, List.of(() -> "ROLE-003"));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, FINANCE));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void submitsAndSendsOneReminderThroughExistingMessagePipeline() {
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-send-1");
        UUID batchId = submitted.batch().id();
        batches.process(TENANT, COMMUNITY, batchId);

        var result = batches.get(batchId);
        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.counts().sent());
        var item = result.items().get(0);
        assertEquals("SENT", item.status());
        assertNotNull(item.reminderId());
        assertNotNull(item.messageId());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                Integer.class, CONVERSATION));
        assertEquals(item.messageId(), seed.queryForObject("SELECT id FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                UUID.class, CONVERSATION));
        assertEquals(3, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?",
                Integer.class, batchId.toString()));
        assertTrue(seed.queryForObject("SELECT current_stage FROM collection_task WHERE id=?", Integer.class, TASK) >= 1);
    }

    @Test
    void sameKeyReplaysAndConcurrentWorkersSendOnlyOnce() {
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-replay-1");
        var replay = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-replay-1");
        assertTrue(replay.replayed());
        assertEquals(submitted.batch().id(), replay.batch().id());

        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> batches.process(TENANT, COMMUNITY, submitted.batch().id()));
        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> batches.process(TENANT, COMMUNITY, submitted.batch().id()));
        CompletableFuture.allOf(first, second).join();
        assertEquals(1, batches.get(submitted.batch().id()).counts().sent());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND stage=1",
                Integer.class, TASK));
    }

    @Test
    void differentBatchesForSameTaskStillSendAtMostOnce() {
        var first = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-same-task-a");
        var second = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-same-task-b");
        CompletableFuture<Void> a = CompletableFuture.runAsync(() -> batches.process(TENANT, COMMUNITY, first.batch().id()));
        CompletableFuture<Void> b = CompletableFuture.runAsync(() -> batches.process(TENANT, COMMUNITY, second.batch().id()));
        CompletableFuture.allOf(a, b).join();
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                Integer.class, CONVERSATION));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND status='SENT'",
                Integer.class, TASK));
        assertEquals(1, batches.get(first.batch().id()).counts().sent() + batches.get(second.batch().id()).counts().sent());
    }

    @Test
    void pausedOpenDisputeAndPaidBillAreEachSkipped() {
        seed.update("UPDATE collection_task SET status='PAUSED' WHERE id=?", TASK);
        var paused = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-paused-1");
        batches.process(TENANT, COMMUNITY, paused.batch().id());
        assertEquals("TASK_PAUSED", batches.get(paused.batch().id()).items().get(0).reasonCode());

        seed.update("UPDATE collection_task SET status='ACTIVE' WHERE id=?", TASK);
        seed.update("INSERT INTO service_dispute(id,tenant_id,community_id,unit_id,owner_account_id,reason,status,version)"
                        + " VALUES(?,?,?,?,?,'测试争议','OPEN',0)", UUID.randomUUID(), TENANT, COMMUNITY, UNIT, OWNER);
        var disputed = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-dispute-1");
        batches.process(TENANT, COMMUNITY, disputed.batch().id());
        assertEquals("OPEN_DISPUTE", batches.get(disputed.batch().id()).items().get(0).reasonCode());

        seed.update("UPDATE service_dispute SET status='CLOSED'");
        seed.update("UPDATE bill SET status='PAID',paid_amount=1000,unpaid_amount=0 WHERE id=?", BILL);
        var paid = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-paid-2");
        batches.process(TENANT, COMMUNITY, paid.batch().id());
        assertEquals("BILL_NOT_COLLECTIBLE", batches.get(paid.batch().id()).items().get(0).reasonCode());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?",
                Integer.class, TASK));
    }

    @Test
    void paymentCommitWhileBatchWaitsOnBillRowLockIsObservedBeforeSending() throws Exception {
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-bill-lock-1");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (var lockConnection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            lockConnection.setAutoCommit(false);
            try (var lock = lockConnection.prepareStatement("SELECT id FROM bill WHERE id=? FOR UPDATE")) {
                lock.setObject(1, BILL);
                lock.executeQuery().close();
            }
            Future<?> processing = executor.submit(() -> batches.process(TENANT, COMMUNITY, submitted.batch().id()));
            Thread.sleep(250);
            assertTrue(!processing.isDone(), "批量处理应等待账单行锁后再检查资格");
            try (var settle = lockConnection.prepareStatement("UPDATE bill SET status='PAID',paid_amount=1000,unpaid_amount=0 WHERE id=?")) {
                settle.setObject(1, BILL);
                settle.executeUpdate();
            }
            lockConnection.commit();
            processing.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        var result = batches.get(submitted.batch().id());
        assertEquals("SKIPPED", result.items().get(0).status());
        assertEquals("BILL_NOT_COLLECTIBLE", result.items().get(0).reasonCode());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?",
                Integer.class, TASK));
    }

    @Test
    void cancellationCommitWhileBatchWaitsOnBillRowLockIsObservedBeforeSending() throws Exception {
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-cancel-lock-1");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (var lockConnection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            lockConnection.setAutoCommit(false);
            try (var lock = lockConnection.prepareStatement("SELECT id FROM bill WHERE id=? FOR UPDATE")) {
                lock.setObject(1, BILL);
                lock.executeQuery().close();
            }
            Future<?> processing = executor.submit(() -> batches.process(TENANT, COMMUNITY, submitted.batch().id()));
            Thread.sleep(250);
            assertTrue(!processing.isDone());
            try (var cancel = lockConnection.prepareStatement("UPDATE bill SET status='CANCELLED' WHERE id=?")) {
                cancel.setObject(1, BILL);
                cancel.executeUpdate();
            }
            lockConnection.commit();
            processing.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertEquals("BILL_NOT_COLLECTIBLE", batches.get(submitted.batch().id()).items().get(0).reasonCode());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?", Integer.class, TASK));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 6, 7, 14, 15, 29, 30})
    void selectsOnlyHighestEligibleReminderThreshold(int arrearsDays) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        seed.update("UPDATE bill SET due_date=? WHERE id=?", today.minusDays(arrearsDays), BILL);
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-threshold-" + arrearsDays);
        batches.process(TENANT, COMMUNITY, submitted.batch().id());
        var item = batches.get(submitted.batch().id()).items().get(0);
        Integer expected = null;
        if (arrearsDays >= 30) expected = 30;
        else if (arrearsDays >= 15) expected = 15;
        else if (arrearsDays >= 7) expected = 7;
        else if (arrearsDays >= 1) expected = 1;
        assertEquals(expected, item.stage());
        if (expected == null) {
            assertEquals("NO_ELIGIBLE_STAGE", item.reasonCode());
            assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?", Integer.class, TASK));
        } else {
            assertEquals(expected == 30 ? "AWAITING_APPROVAL" : "SENT", item.status());
            assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?", Integer.class, TASK));
            assertEquals(expected == 30 ? 0 : 1,
                    seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'", Integer.class, CONVERSATION));
        }
    }

    @Test
    void stageChangeBeforeExecutionSkipsWithoutAutoUpgradingOrSending() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        seed.update("UPDATE bill SET due_date=? WHERE id=?", today.minusDays(1), BILL);
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-stage-change-1");
        seed.update("UPDATE bill SET due_date=? WHERE id=?", today.minusDays(31), BILL);
        batches.process(TENANT, COMMUNITY, submitted.batch().id());
        var item = batches.get(submitted.batch().id()).items().get(0);
        assertEquals(1, item.stage());
        assertEquals("SKIPPED", item.status());
        assertEquals("STAGE_CHANGED", item.reasonCode());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?", Integer.class, TASK));
    }

    @Test
    void dailyScannerAndBatchSerializeOnTheSameUnitLock() throws Exception {
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-scan-lock-1");
        var bill = billing.findBill(TENANT, BILL).orElseThrow();
        CountDownLatch scannerHasLock = new CountDownLatch(1);
        CountDownLatch releaseScanner = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            if (first.getAndSet(false)) {
                scannerHasLock.countDown();
                if (!releaseScanner.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("scanner lock barrier timeout");
            }
            return null;
        }).when(unitLocks).lock(TENANT, UNIT);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> scan = executor.submit(() -> {
                try (var scope = TenantContext.bind(new TenantContext(TENANT, COMMUNITY, FINANCE))) {
                    dailyScan.processBillReminderInNewTransaction(TENANT, COMMUNITY, bill, LocalDate.now());
                }
            });
            assertTrue(scannerHasLock.await(5, TimeUnit.SECONDS));
            Future<?> batch = executor.submit(() -> batches.process(TENANT, COMMUNITY, submitted.batch().id()));
            Thread.sleep(250);
            assertTrue(!batch.isDone(), "批量发送必须等待扫描器持有的房屋锁");
            releaseScanner.countDown();
            scan.get(10, TimeUnit.SECONDS);
            batch.get(10, TimeUnit.SECONDS);
        } finally {
            releaseScanner.countDown();
            executor.shutdownNow();
            org.mockito.Mockito.reset(unitLocks);
        }
        var result = batches.get(submitted.batch().id());
        assertEquals("SKIPPED", result.items().get(0).status());
        assertEquals("NODE_ALREADY_PROCESSED", result.items().get(0).reasonCode());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND stage=1",
                Integer.class, TASK));
    }

    @Test
    void settledBillIsSkippedAndD30NeedsApprovalBeforeExistingSendExecutorRuns() {
        seed.update("UPDATE bill SET status='PAID',paid_amount=1000,unpaid_amount=0 WHERE id=?", BILL);
        var settled = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-paid-1");
        batches.process(TENANT, COMMUNITY, settled.batch().id());
        assertEquals("SKIPPED", batches.get(settled.batch().id()).items().get(0).status());

        seed.update("UPDATE bill SET status='CONFIRMED_UNPAID',paid_amount=0,unpaid_amount=1000,due_date=? WHERE id=?",
                LocalDate.now().minusDays(31), BILL);
        seed.update("UPDATE collection_task SET current_stage=0,version=version+1 WHERE id=?", TASK);
        var letter = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-letter-1");
        batches.process(TENANT, COMMUNITY, letter.batch().id());
        var waiting = batches.get(letter.batch().id()).items().get(0);
        assertEquals("AWAITING_APPROVAL", waiting.status());
        assertNotNull(waiting.approvalId());
        assertNull(waiting.messageId());
        assertEquals(FINANCE, seed.queryForObject("SELECT requester_id FROM approval_request WHERE id=?", UUID.class,
                waiting.approvalId()));

        MapApproval approval = seed.query("SELECT id,version FROM approval_request WHERE id=?",
                rs -> rs.next() ? new MapApproval(rs.getObject(1, UUID.class), rs.getString(2)) : null, waiting.approvalId());
        assertNotNull(approval);
        var approved = approvals.approve(approval.id(), approval.version(), "batch-letter-approve-1",
                new ApprovalDtos.ApprovalDecisionRequest("确认发送催缴函", null));
        assertEquals("APPROVED", approved.payload().status());
        assertEquals("SENT", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?", String.class, waiting.reminderId()));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                Integer.class, CONVERSATION));
    }

    @Test
    void rejectedOrExpiredD30ApprovalCannotBeRevivedByAnotherBatch() {
        seed.update("UPDATE bill SET due_date=? WHERE id IN (?,?)", LocalDate.now().minusDays(31), BILL, BILL_2);
        var first = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-letter-reject-1");
        var second = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK_2)), "batch-letter-expire-1");
        batches.process(TENANT, COMMUNITY, first.batch().id());
        batches.process(TENANT, COMMUNITY, second.batch().id());
        UUID rejectId = batches.get(first.batch().id()).items().get(0).approvalId();
        UUID expireId = batches.get(second.batch().id()).items().get(0).approvalId();
        String rejectVersion = seed.queryForObject("SELECT version::text FROM approval_request WHERE id=?", String.class, rejectId);
        String expireVersion = seed.queryForObject("SELECT version::text FROM approval_request WHERE id=?", String.class, expireId);
        assertEquals("REJECTED", approvals.reject(rejectId, rejectVersion,
                new ApprovalDtos.ApprovalDecisionRequest("不批准", null)).status());
        seed.update("UPDATE approval_request SET created_at=now()-interval '2 days',expires_at=now()-interval '1 day' WHERE id=?", expireId);
        assertEquals(1, approvals.expireApproval(TENANT, COMMUNITY, expireId, java.time.Instant.now()));

        var rejectedAgain = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-letter-reject-2");
        var expiredAgain = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK_2)), "batch-letter-expire-2");
        batches.process(TENANT, COMMUNITY, rejectedAgain.batch().id());
        batches.process(TENANT, COMMUNITY, expiredAgain.batch().id());
        assertEquals("SKIPPED", batches.get(rejectedAgain.batch().id()).items().get(0).status());
        assertEquals("APPROVAL_NOT_PENDING", batches.get(rejectedAgain.batch().id()).items().get(0).reasonCode());
        assertEquals("APPROVAL_NOT_PENDING", batches.get(expiredAgain.batch().id()).items().get(0).reasonCode());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                Integer.class, CONVERSATION));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM approval_request WHERE action_type='COLLECTION_LETTER_SEND' AND target_id IN (?,?)",
                Integer.class, TASK, TASK_2));
    }

    @Test
    void itemAuditFailureRollsBackMessageAndReminderThenSafeRetrySends() {
        doAnswer(invocation -> {
            var event = (com.propertyagent.server.operations.api.OperationsEvent) invocation.getArgument(0);
            if ("COLLECTION_REMINDER_BATCH_ITEM_SENT".equals(event.action()))
                throw new IllegalStateException("test audit storage unavailable");
            return invocation.callRealMethod();
        }).when(audits).append(org.mockito.ArgumentMatchers.any());

        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-audit-1");
        batches.process(TENANT, COMMUNITY, submitted.batch().id());
        var failed = batches.get(submitted.batch().id());
        assertEquals("FAILED", failed.items().get(0).status());
        assertEquals("FAILURE", seed.queryForObject("SELECT result FROM audit_event WHERE action='COLLECTION_REMINDER_BATCH_ITEM_FAILED' "
                + "AND object_id=? ORDER BY occurred_at DESC LIMIT 1", String.class, TASK));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?",
                Integer.class, TASK));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                Integer.class, CONVERSATION));

        org.mockito.Mockito.reset(audits);
        var retry = batches.retry(submitted.batch().id(), "batch-audit-retry-1");
        batches.process(TENANT, COMMUNITY, retry.batch().id());
        assertEquals("SENT", batches.get(retry.batch().id()).items().get(0).status());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?",
                Integer.class, TASK));
    }

    @Test
    void partialFailureRetryContainsOnlyFailedItemAndKeepsPriorSuccess() {
        doAnswer(invocation -> {
            var event = (com.propertyagent.server.operations.api.OperationsEvent) invocation.getArgument(0);
            if ("COLLECTION_REMINDER_BATCH_ITEM_SENT".equals(event.action()) && TASK_2.equals(event.objectId()))
                throw new IllegalStateException("second item audit failed");
            return invocation.callRealMethod();
        }).when(audits).append(org.mockito.ArgumentMatchers.any());
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK, TASK_2)), "batch-partial-1");
        batches.process(TENANT, COMMUNITY, submitted.batch().id());
        var original = batches.get(submitted.batch().id());
        assertEquals(1, original.counts().sent());
        assertEquals(1, original.counts().failed());
        org.mockito.Mockito.reset(audits);

        var retry = batches.retry(submitted.batch().id(), "batch-partial-retry-1");
        assertEquals(1, retry.batch().items().size());
        assertEquals(TASK_2, retry.batch().items().get(0).taskId());
        batches.process(TENANT, COMMUNITY, retry.batch().id());
        assertEquals(1, batches.get(retry.batch().id()).counts().sent());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND status='SENT'",
                Integer.class, TASK));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND status='SENT'",
                Integer.class, TASK_2));
    }

    @Test
    void workflowRedeliveryProcessesOnlyItemsStillPending() {
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK, TASK_2)), "batch-redelivery-1");
        seed.update("UPDATE collection_reminder_batch_item SET status='SKIPPED',reason_code='ALREADY_DONE',processed_at=now() "
                + "WHERE batch_id=? AND task_id=?", submitted.batch().id(), TASK);
        String payload = "{\"schemaVersion\":\"v1\",\"batchId\":\"" + submitted.batch().id() + "\"}";
        try (var scope = TenantContext.bind(new TenantContext(TENANT, COMMUNITY, FINANCE))) {
            handler.handle(payload);
        }
        var result = batches.get(submitted.batch().id());
        assertEquals(1, result.counts().skipped());
        assertEquals(1, result.counts().sent());
        assertEquals("SENT", result.items().stream().filter(item -> TASK_2.equals(item.taskId()))
                .findFirst().orElseThrow().status());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?",
                Integer.class, TASK_2));
    }

    @Test
    void interruptedRetryKeepsPendingStageAndExcludesAllPriorResults() {
        var sentBatch = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-interrupted-sent");
        batches.process(TENANT, COMMUNITY, sentBatch.batch().id());
        var sent = batches.get(sentBatch.batch().id()).items().get(0);

        seed.update("UPDATE bill SET due_date=? WHERE id=?", LocalDate.now().minusDays(31), BILL_2);
        var approvalBatch = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK_2)), "batch-interrupted-approval");
        batches.process(TENANT, COMMUNITY, approvalBatch.batch().id());
        var awaiting = batches.get(approvalBatch.batch().id()).items().get(0);
        assertEquals("AWAITING_APPROVAL", awaiting.status());

        var skippedBatch = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK_3)), "batch-interrupted-skipped");
        batches.process(TENANT, COMMUNITY, skippedBatch.batch().id());
        var skipped = batches.get(skippedBatch.batch().id()).items().get(0);
        assertEquals("SKIPPED", skipped.status());

        var parent = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK, TASK_2, TASK_3, TASK_4)),
                "batch-interrupted-parent");
        seed.update("UPDATE collection_reminder_batch_item SET stage=1,status='SENT',reminder_id=?,message_id=?,processed_at=now() "
                        + "WHERE batch_id=? AND task_id=?", sent.reminderId(), sent.messageId(), parent.batch().id(), TASK);
        seed.update("UPDATE collection_reminder_batch_item SET stage=30,status='AWAITING_APPROVAL',reminder_id=?,approval_id=?,processed_at=now() "
                        + "WHERE batch_id=? AND task_id=?", awaiting.reminderId(), awaiting.approvalId(), parent.batch().id(), TASK_2);
        seed.update("UPDATE collection_reminder_batch_item SET stage=NULL,status='SKIPPED',reason_code=?,processed_at=now() "
                        + "WHERE batch_id=? AND task_id=?", skipped.reasonCode(), parent.batch().id(), TASK_3);
        seed.update("UPDATE collection_reminder_batch SET status='INTERRUPTED',completed_at=now() WHERE id=?", parent.batch().id());
        seed.update("UPDATE bill SET due_date=? WHERE id=?", LocalDate.now().minusDays(20), BILL_4);

        var retry = batches.retry(parent.batch().id(), "batch-interrupted-retry");
        assertEquals(1, retry.batch().items().size());
        assertEquals(TASK_4, retry.batch().items().get(0).taskId());
        assertEquals(1, retry.batch().items().get(0).stage());
        batches.process(TENANT, COMMUNITY, retry.batch().id());
        var retryResult = batches.get(retry.batch().id()).items().get(0);
        assertEquals(1, retryResult.stage());
        assertEquals("SKIPPED", retryResult.status());
        assertEquals("STAGE_CHANGED", retryResult.reasonCode());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND stage=1", Integer.class, TASK));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=? AND stage=30", Integer.class, TASK_2));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder WHERE collection_task_id=?", Integer.class, TASK_4));
    }

    @Test
    void notificationFailureDoesNotPersistSensitiveExceptionText() {
        doThrow(new IllegalStateException("SENSITIVE-SENTINEL credential=private"))
                .when(notificationAdapter).sendOwnerReminder(any(UUID.class), any(UUID.class), any(UUID.class),
                        any(UUID.class), anyString(), anyString());
        var submitted = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-safe-error-1");
        batches.process(TENANT, COMMUNITY, submitted.batch().id());
        var result = batches.get(submitted.batch().id());
        assertEquals("FAILED", result.items().get(0).status());
        assertEquals("MESSAGE_NOT_CREATED", result.items().get(0).reasonCode());
        String skipReason = seed.queryForObject("SELECT skip_reason FROM collection_reminder WHERE collection_task_id=?",
                String.class, TASK);
        assertEquals("站内消息发送失败", skipReason);
        assertTrue(!skipReason.contains("SENSITIVE-SENTINEL"));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=? AND reason LIKE '%SENSITIVE-SENTINEL%'",
                Integer.class, submitted.batch().id().toString()));
        org.mockito.Mockito.reset(notificationAdapter);
    }

    @Test
    void retryRefreshesFailedReminderWithCurrentPartialBalanceAndReusesItsId() {
        seed.update("DELETE FROM conversation WHERE id=?", CONVERSATION);
        var firstBatch = batches.submit(new CollectionReminderBatchDtos.SubmitRequest(List.of(TASK)), "batch-balance-retry-1");
        batches.process(TENANT, COMMUNITY, firstBatch.batch().id());
        var failed = batches.get(firstBatch.batch().id()).items().get(0);
        assertEquals("FAILED", failed.status());
        UUID reminderId = failed.reminderId();
        assertTrue(seed.queryForObject("SELECT content FROM collection_reminder WHERE id=?", String.class, reminderId)
                .contains("1000.00"));

        seed.update("UPDATE bill SET status='PARTIALLY_PAID',paid_amount=500,unpaid_amount=500 WHERE id=?", BILL);
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,now(),now())",
                CONVERSATION, TENANT, COMMUNITY, OWNER, UNIT);
        var retry = batches.retry(firstBatch.batch().id(), "batch-balance-retry-2");
        batches.process(TENANT, COMMUNITY, retry.batch().id());
        var sent = batches.get(retry.batch().id()).items().get(0);
        assertEquals("SENT", sent.status());
        assertEquals(reminderId, sent.reminderId());
        String updatedContent = seed.queryForObject("SELECT content FROM collection_reminder WHERE id=?", String.class, reminderId);
        assertTrue(updatedContent.contains("500.00"));
        assertTrue(!updatedContent.contains("1000.00"));
        String message = seed.queryForObject("SELECT content FROM message WHERE id=?", String.class, sent.messageId());
        assertTrue(message.contains("500.00"));
        assertTrue(!message.contains("1000.00"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM message WHERE conversation_id=? AND sender_type='AGENT'",
                Integer.class, CONVERSATION));
    }

    private record MapApproval(UUID id, String version) { }
}
