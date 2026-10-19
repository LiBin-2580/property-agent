package com.propertyagent.server.collection;

import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 27.d-S1 Blocking-01：人工验收样本 SQL 的清理边界与可重复执行证明。
 *
 * <p>在隔离 PostgreSQL 中加载真实 Migration 与演示种子，再连续执行两次
 * manual-test-setup.sql，断言：
 * <ul>
 *   <li>非 S1 演示账单/任务/会话/消息/空批次行数完全不变；</li>
 *   <li>空批次不会被无界清理语句删除；</li>
 *   <li>message 不可变触发器仍然存在；</li>
 *   <li>脚本可重复执行并稳定产出 S1 测试数据。</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class CollectionNotificationSampleSqlIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OWNER = UUID.fromString("cccccccc-0000-0000-0000-000000000004");
    private static final UUID UNIT = UUID.fromString("eeeeeeee-0000-0000-0000-000000000004");
    private static final UUID NORMAL_CONVERSATION = UUID.fromString("5a1e0000-0000-4000-8000-00000000f001");
    private static final UUID NORMAL_MESSAGE = UUID.fromString("5a1e0000-0000-4000-8000-00000000f002");
    private static final UUID EMPTY_BATCH = UUID.fromString("5a1e0000-0000-4000-8000-00000000f003");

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
    }

    @MockitoBean MinioClient minioClient;

    private JdbcTemplate admin;

    @BeforeEach
    void setUp() {
        admin = new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void sampleScriptOnlyDeletesItsOwnNamespaceAndIsRepeatable() throws Exception {
        Path repoRoot = Path.of("..", "..").toAbsolutePath().normalize();
        POSTGRES.copyFileToContainer(MountableFile.forHostPath(
                repoRoot.resolve("scripts/seed-demo.sql")), "/tmp/seed-demo.sql");
        POSTGRES.copyFileToContainer(MountableFile.forHostPath(
                repoRoot.resolve("scripts/s1-manual-test-setup.sql")), "/tmp/manual-test-setup.sql");

        assertPsqlOk("/tmp/seed-demo.sql", true);

        // 非 S1 演示数据：普通会话 + 不可变消息 + 空批次（旧脚本会误删空批次）。
        admin.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                        + "control_state,version) VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0)",
                NORMAL_CONVERSATION, TENANT, COMMUNITY, OWNER, UNIT);
        admin.update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,sender_name,"
                        + "channel,content) VALUES(?,?,?,?,'OWNER','张三','OWNER_WEB','保留消息')",
                NORMAL_MESSAGE, TENANT, COMMUNITY, NORMAL_CONVERSATION);
        admin.update("INSERT INTO collection_reminder_batch(id,tenant_id,community_id,created_by,key_hash,"
                        + "request_hash,status,created_at,completed_at) VALUES(?,?,?,?,?,?,'COMPLETED',now(),now())",
                EMPTY_BATCH, TENANT, COMMUNITY, UUID.fromString("aaaaaaaa-0000-0000-0000-000000000013"),
                "a".repeat(64), "b".repeat(64));

        String normalBillCount = count("SELECT count(*) FROM bill WHERE no='BILL-202603-004'");
        String normalTaskCount = count("SELECT count(*) FROM collection_task WHERE bill_id="
                + "(SELECT id FROM bill WHERE no='BILL-202603-004')");
        String normalConversationCount = count("SELECT count(*) FROM conversation WHERE id='" + NORMAL_CONVERSATION + "'");
        String normalMessageCount = count("SELECT count(*) FROM message WHERE id='" + NORMAL_MESSAGE + "'");
        String emptyBatchCount = count("SELECT count(*) FROM collection_reminder_batch WHERE id='" + EMPTY_BATCH + "'");

        assertPsqlOk("/tmp/manual-test-setup.sql", false);
        assertPsqlOk("/tmp/manual-test-setup.sql", false);

        assertEquals(normalBillCount, count("SELECT count(*) FROM bill WHERE no='BILL-202603-004'"));
        assertEquals(normalTaskCount, count("SELECT count(*) FROM collection_task WHERE bill_id="
                + "(SELECT id FROM bill WHERE no='BILL-202603-004')"));
        assertEquals(normalConversationCount, count("SELECT count(*) FROM conversation WHERE id='" + NORMAL_CONVERSATION + "'"));
        assertEquals(normalMessageCount, count("SELECT count(*) FROM message WHERE id='" + NORMAL_MESSAGE + "'"));
        assertEquals(emptyBatchCount, count("SELECT count(*) FROM collection_reminder_batch WHERE id='" + EMPTY_BATCH + "'"),
                "空批次不得被无界清理语句删除");
        assertEquals("1", count("SELECT count(*) FROM pg_trigger WHERE tgname='message_immutable'"),
                "message 不可变触发器必须保留");

        // 两次执行后仅保留本次运行的 S1 数据：4 个固定节点 + 首次建会话 + D30。
        assertEquals("6", count("SELECT count(*) FROM bill WHERE no LIKE 'S1-TEST-%'"));
        assertEquals("6", count("SELECT count(*) FROM collection_task ct JOIN bill b ON b.id=ct.bill_id "
                + "WHERE b.no LIKE 'S1-TEST-%'"));
        assertTrue(Integer.parseInt(count("SELECT count(*) FROM bill WHERE no LIKE 'S1-TEST-NEW-%'")) >= 1);
        assertTrue(Integer.parseInt(count("SELECT count(*) FROM bill WHERE no LIKE 'S1-TEST-D30-%'")) >= 1);
    }

    private void assertPsqlOk(String scriptPath, boolean singleTransaction) throws Exception {
        java.util.List<String> command = new java.util.ArrayList<>(java.util.List.of(
                "psql", "-U", "postgres", "-d", "property_app"));
        if (singleTransaction) {
            command.add("--single-transaction");
        }
        command.addAll(java.util.List.of("-v", "ON_ERROR_STOP=1", "-f", scriptPath));
        var result = POSTGRES.execInContainer(command.toArray(String[]::new));
        assertEquals(0, result.getExitCode(),
                "psql " + scriptPath + " failed\nSTDOUT:\n" + result.getStdout()
                        + "\nSTDERR:\n" + result.getStderr());
    }

    private String count(String sql) {
        return admin.queryForObject(sql, String.class);
    }
}
