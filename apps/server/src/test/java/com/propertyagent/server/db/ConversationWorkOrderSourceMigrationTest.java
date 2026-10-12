package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P016-B04-23.c：V31 forward-only、来源唯一/复合外键、不可变指纹与双域 FORCE RLS。 */
@Testcontainers(disabledWithoutDocker = true)
class ConversationWorkOrderSourceMigrationTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID COMMUNITY = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID LEGACY_MESSAGE_TENANT = UUID.fromString("abababab-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID LEGACY_MESSAGE_COMMUNITY = UUID.fromString("abababab-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID OWNER_CONTACT = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID OWNER = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID STAFF = UUID.fromString("abababab-abab-abab-abab-abababababab");
    private static final UUID BUILDING = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    private static final UUID UNIT = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    private static final UUID LEGACY_CONVERSATION = UUID.randomUUID();
    private static final UUID LEGACY_MESSAGE = UUID.randomUUID();
    private static final UUID LEGACY_MISMATCHED_MESSAGE = UUID.randomUUID();
    private static final UUID LEGACY_WORK_ORDER = UUID.randomUUID();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @Test
    void v31PreservesLegacyRowsAndEnforcesSourceFactsAndRls() throws Exception {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").target("30").load().migrate();
        seedLegacyConversationMessageAndWorkOrder();

        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();

        try (Connection connection = superUserConnection(); Statement statement = connection.createStatement()) {
            assertEquals(1, scalar(statement, "SELECT count(*) FROM work_order WHERE id='" + LEGACY_WORK_ORDER + "'"),
                    "V31 保留历史工单");
            assertEquals(0, scalar(statement, "SELECT count(*) FROM conversation_work_order_source"),
                    "V31 不回填历史来源");
            assertEquals(1, scalar(statement, "SELECT count(*) FROM message WHERE id='"
                    + LEGACY_MISMATCHED_MESSAGE + "'"), "V31 保留双域与会话不一致的历史消息");
            assertEquals(1, scalar(statement,
                    "SELECT relforcerowsecurity::int FROM pg_class WHERE oid='conversation_work_order_source'::regclass"),
                    "来源表强制执行 RLS");
        }

        UUID conversation2 = UUID.randomUUID();
        UUID ownerMessage = UUID.randomUUID();
        UUID agentMessage = UUID.randomUUID();
        UUID workOrder2 = UUID.randomUUID();
        UUID workOrder3 = UUID.randomUUID();
        insertConversation(conversation2);
        insertMessage(ownerMessage, conversation2, "OWNER");
        insertMessage(agentMessage, conversation2, "AGENT");
        insertWorkOrder(workOrder2, "WO-23C-000002");
        insertWorkOrder(workOrder3, "WO-23C-000003");
        insertSource(UUID.randomUUID(), LEGACY_CONVERSATION, LEGACY_MESSAGE, "OWNER", workOrder2);

        assertRejected(() -> insertSource(UUID.randomUUID(), LEGACY_CONVERSATION, LEGACY_MESSAGE,
                "OWNER", workOrder3), "同一来源消息不能创建第二个工单");
        assertRejected(() -> insertSource(UUID.randomUUID(), conversation2, ownerMessage,
                "OWNER", workOrder2), "同一工单不能关联第二个来源消息");
        assertRejected(() -> insertSource(UUID.randomUUID(), conversation2, agentMessage,
                "AGENT", workOrder3), "Agent 消息不能作为人工来源");
        assertRejected(() -> insertSource(UUID.randomUUID(), conversation2, LEGACY_MESSAGE,
                "OWNER", workOrder3), "来源消息必须属于指定会话");
        assertRejected(() -> insertSource(UUID.randomUUID(), LEGACY_CONVERSATION,
                LEGACY_MISMATCHED_MESSAGE, "OWNER", workOrder3),
                "历史双域不一致消息不得成为新来源");
        assertRejected(() -> insertSource(UUID.randomUUID(), conversation2, ownerMessage,
                "OWNER", workOrder3, UUID.randomUUID()), "创建员工必须属于相同双域且真实存在");
        assertRejected(() -> execute("UPDATE conversation_work_order_source SET initial_request_hash='"
                + "b".repeat(64) + "' WHERE source_message_id='" + LEGACY_MESSAGE + "'"),
                "首次指纹不可变");
        assertRejected(() -> execute("DELETE FROM conversation_work_order_source WHERE source_message_id='"
                + LEGACY_MESSAGE + "'"), "来源事实不可删除");

        try (Connection connection = appRoleConnection(); Statement statement = connection.createStatement()) {
            statement.execute("SELECT set_config('app.tenant_id', '" + TENANT + "', false)");
            statement.execute("SELECT set_config('app.community_id', '" + COMMUNITY + "', false)");
            assertEquals(1, scalar(statement, "SELECT count(*) FROM conversation_work_order_source"),
                    "正确双域能读来源事实");
            statement.execute("SELECT set_config('app.community_id', '99999999-9999-9999-9999-999999999999', false)");
            assertEquals(0, scalar(statement, "SELECT count(*) FROM conversation_work_order_source"),
                    "跨 Community 不可读来源事实");
            String unauthorizedInsert = sourceInsertSql(UUID.randomUUID(), conversation2, ownerMessage,
                    "OWNER", workOrder3, STAFF);
            assertThrows(SQLException.class, () -> statement.execute(unauthorizedInsert),
                    "FORCE RLS WITH CHECK 必须拒绝错误 Community 的来源写入");
            statement.execute("SELECT set_config('app.tenant_id', '', false)");
            statement.execute("SELECT set_config('app.community_id', '" + COMMUNITY + "', false)");
            assertEquals(0, scalar(statement, "SELECT count(*) FROM conversation_work_order_source"),
                    "缺少 Tenant 上下文时不可读来源事实");
            assertThrows(SQLException.class, () -> statement.execute(unauthorizedInsert),
                    "FORCE RLS WITH CHECK 必须拒绝缺少 Tenant 的来源写入");
        }
    }

    private static void seedLegacyConversationMessageAndWorkOrder() throws SQLException {
        try (Connection connection = superUserConnection(); Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO tenant (id,name) VALUES ('" + TENANT + "','23c migration test')");
            statement.execute("INSERT INTO tenant (id,name) VALUES ('" + LEGACY_MESSAGE_TENANT
                    + "','23c legacy message test tenant')");
            statement.execute("INSERT INTO community (id,tenant_id,name) VALUES ('" + COMMUNITY + "','" + TENANT + "','23c test community')");
            statement.execute("INSERT INTO community (id,tenant_id,name) VALUES ('" + LEGACY_MESSAGE_COMMUNITY
                    + "','" + LEGACY_MESSAGE_TENANT + "','legacy mismatched message community')");
            statement.execute("INSERT INTO owner_contact (id,tenant_id,community_id,name,phone) VALUES ('"
                    + OWNER_CONTACT + "','" + TENANT + "','" + COMMUNITY + "','owner','13900000000')");
            statement.execute("INSERT INTO owner_account (id,tenant_id,community_id,contact_id,phone,password_hash) VALUES ('"
                    + OWNER + "','" + TENANT + "','" + COMMUNITY + "','" + OWNER_CONTACT + "','13900000000','test-hash')");
            statement.execute("INSERT INTO internal_account (id,tenant_id,community_id,username,display_name,password_hash) VALUES ('"
                    + STAFF + "','" + TENANT + "','" + COMMUNITY + "','23c-staff','客服','test-hash')");
            statement.execute("INSERT INTO building (id,tenant_id,community_id,name) VALUES ('" + BUILDING
                    + "','" + TENANT + "','" + COMMUNITY + "','building')");
            statement.execute("INSERT INTO property_unit (id,tenant_id,community_id,building_id,name,area) VALUES ('"
                    + UNIT + "','" + TENANT + "','" + COMMUNITY + "','" + BUILDING + "','unit-1',60)");
        }
        insertConversation(LEGACY_CONVERSATION);
        insertMessage(LEGACY_MESSAGE, LEGACY_CONVERSATION, "OWNER");
        execute("INSERT INTO message (id,tenant_id,community_id,conversation_id,sender_type,sender_name,channel,content) VALUES ('"
                + LEGACY_MISMATCHED_MESSAGE + "','" + LEGACY_MESSAGE_TENANT + "','" + LEGACY_MESSAGE_COMMUNITY + "','"
                + LEGACY_CONVERSATION + "','OWNER','sender','OFFLINE','legacy mismatch')");
        insertWorkOrder(LEGACY_WORK_ORDER, "WO-23C-000001");
    }

    private static void insertConversation(UUID id) throws SQLException {
        execute("INSERT INTO conversation (id,tenant_id,community_id,owner_account_id) VALUES ('"
                + id + "','" + TENANT + "','" + COMMUNITY + "','" + OWNER + "')");
    }

    private static void insertMessage(UUID id, UUID conversationId, String senderType) throws SQLException {
        execute("INSERT INTO message (id,tenant_id,community_id,conversation_id,sender_type,sender_name,channel,content) VALUES ('"
                + id + "','" + TENANT + "','" + COMMUNITY + "','" + conversationId + "','" + senderType
                + "','sender','OFFLINE','message')");
    }

    private static void insertWorkOrder(UUID id, String number) throws SQLException {
        execute("INSERT INTO work_order (id,tenant_id,community_id,unit_id,no,description,contact_phone) VALUES ('"
                + id + "','" + TENANT + "','" + COMMUNITY + "','" + UNIT + "','" + number + "','description','13900000000')");
    }

    private static void insertSource(UUID id, UUID conversationId, UUID messageId, String senderType,
                                     UUID workOrderId) throws SQLException {
        insertSource(id, conversationId, messageId, senderType, workOrderId, STAFF);
    }

    private static void insertSource(UUID id, UUID conversationId, UUID messageId, String senderType,
                                     UUID workOrderId, UUID createdBy) throws SQLException {
        execute(sourceInsertSql(id, conversationId, messageId, senderType, workOrderId, createdBy));
    }

    private static String sourceInsertSql(UUID id, UUID conversationId, UUID messageId, String senderType,
                                          UUID workOrderId, UUID createdBy) {
        return "INSERT INTO conversation_work_order_source (id,tenant_id,community_id,conversation_id,"
                + "source_message_id,source_sender_type,work_order_id,fingerprint_version,initial_request_hash,created_by) VALUES ('"
                + id + "','" + TENANT + "','" + COMMUNITY + "','" + conversationId + "','" + messageId
                + "','" + senderType + "','" + workOrderId + "',1,'" + "a".repeat(64) + "','" + createdBy + "')";
    }

    private static void execute(String sql) throws SQLException {
        try (Connection connection = superUserConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static void assertRejected(SqlAction action, String message) {
        assertThrows(SQLException.class, action::run, message);
    }

    private static int scalar(Statement statement, String sql) throws SQLException {
        try (ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getInt(1);
        }
    }

    private static Connection superUserConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "postgres", "test");
    }

    private static Connection appRoleConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws SQLException;
    }
}
