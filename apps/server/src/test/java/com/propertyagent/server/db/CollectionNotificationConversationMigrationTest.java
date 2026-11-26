package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V34 真实数据库增量升级：会话来源约束、专用唯一索引、审批发起人类型与应用角色 RLS。 */
@Testcontainers(disabledWithoutDocker = true)
class CollectionNotificationConversationMigrationTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_COMMUNITY = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID UNIT = UUID.randomUUID();
    private static final UUID OTHER_UNIT = UUID.randomUUID();
    private static final UUID LEGACY_CONVERSATION = UUID.randomUUID();
    private static final UUID APPROVAL = UUID.randomUUID();
    private static int incrementalCount;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @BeforeAll
    static void upgradeWithLegacyConversation() throws SQLException {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").target("33").load().migrate();
        UUID contact = UUID.randomUUID();
        try (Connection connection = admin()) {
            execute(connection, "INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'DISABLED')",
                    OTHER_COMMUNITY, TENANT, "27d-S1迁移同租户另一社区");
            execute(connection, "INSERT INTO owner_contact(id,tenant_id,community_id,name,phone) VALUES(?,?,?,?,?)",
                    contact, TENANT, COMMUNITY, "迁移合成联系人", "13900002744");
            execute(connection, "INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash) "
                    + "VALUES(?,?,?,?,?,?)", OWNER, TENANT, COMMUNITY, contact, "13900002744", "synthetic-unused");
            execute(connection, "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                            + "control_state,version) VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0)",
                    LEGACY_CONVERSATION, TENANT, COMMUNITY, OWNER, UNIT);
        }
        incrementalCount = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate().migrationsExecuted;
    }

    @BeforeEach
    void cleanDedicatedConversations() throws SQLException {
        try (Connection connection = admin()) {
            execute(connection, "DELETE FROM conversation WHERE source='COLLECTION_REMINDER'");
            execute(connection, "DELETE FROM approval_request WHERE id=?", APPROVAL);
        }
    }

    @Test
    void incrementalUpgradePreservesLegacyConversationAsLegacySource() throws SQLException {
        assertEquals(16, incrementalCount, "从 V33 升级时完整执行 V34 至 V49");
        try (Connection connection = admin()) {
            assertEquals(1, scalar(connection, "SELECT count(*) FROM flyway_schema_history WHERE success "
                    + "AND version='44' AND script='V44__staff_finance_demo_conversation.sql'"));
            assertEquals(1, scalar(connection, "SELECT count(*) FROM conversation WHERE id=? "
                    + "AND source='LEGACY' AND source_batch_id IS NULL AND source_item_id IS NULL "
                    + "AND source_approval_id IS NULL", LEGACY_CONVERSATION));
            assertEquals(1, scalar(connection, "SELECT count(*) FROM information_schema.columns "
                    + "WHERE table_name='approval_request' AND column_name='requester_type'"));
            assertEquals(1, scalar(connection, "SELECT count(*) FROM pg_indexes "
                    + "WHERE indexname='uq_collection_notice_conversation'"));
            assertEquals(1, scalar(connection, "SELECT count(*) FROM pg_indexes "
                    + "WHERE indexname='idx_collection_reminder_batch_item_approval'"));
        }
    }

    @Test
    void sourceAndOriginConstraintsRejectInventedProvenance() throws SQLException {
        try (Connection connection = admin()) {
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                            + "control_state,version,source) VALUES(?,?,?,?,?,'OPEN','AGENT_ACTIVE',0,'UNKNOWN')",
                    UUID.randomUUID(), TENANT, COMMUNITY, OWNER, UNIT)).getSQLState());
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                            + "control_state,version,source) VALUES(?,?,?,?,NULL,'OPEN','AGENT_ACTIVE',0,"
                            + "'COLLECTION_REMINDER')",
                    UUID.randomUUID(), TENANT, COMMUNITY, OWNER)).getSQLState(), "系统通知会话必须带房屋");
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                            + "control_state,version,source,source_batch_id) VALUES(?,?,?,?,?,'OPEN',"
                            + "'AGENT_ACTIVE',0,'COLLECTION_REMINDER',?)",
                    UUID.randomUUID(), TENANT, COMMUNITY, OWNER, UNIT, UUID.randomUUID())).getSQLState(),
                    "批次来源必须同时有 batchId 与 itemId");
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                            + "control_state,version,source,source_approval_id) VALUES(?,?,?,?,?,'OPEN',"
                            + "'AGENT_ACTIVE',0,'OWNER',?)",
                    UUID.randomUUID(), TENANT, COMMUNITY, OWNER, OTHER_UNIT, UUID.randomUUID())).getSQLState(),
                    "普通会话不得携带系统通知来源");
            assertEquals(1, execute(connection,
                    "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                            + "control_state,version,source,source_approval_id) VALUES(?,?,?,?,?,'OPEN',"
                            + "'AGENT_ACTIVE',0,'COLLECTION_REMINDER',?)",
                    UUID.randomUUID(), TENANT, COMMUNITY, OWNER, OTHER_UNIT, UUID.randomUUID()),
                    "审批来源只需 approvalId");
        }
    }

    @Test
    void dedicatedConversationIsUniquePerOwnerAndUnit() throws SQLException {
        try (Connection connection = admin()) {
            UUID first = UUID.randomUUID();
            assertEquals(1, insertBatchConversation(connection, first, UNIT));
            assertEquals("23505", assertThrows(SQLException.class,
                    () -> insertBatchConversation(connection, UUID.randomUUID(), UNIT)).getSQLState(),
                    "同业主同房屋只能有一个系统催缴会话");
            assertEquals(1, insertBatchConversation(connection, UUID.randomUUID(), OTHER_UNIT),
                    "不同房屋可各自建立专用会话");
            execute(connection, "DELETE FROM conversation WHERE source='COLLECTION_REMINDER'");
        }
    }

    @Test
    void applicationRoleCannotReadOrWriteOtherCommunityConversations() throws SQLException {
        UUID conversation = UUID.randomUUID();
        try (Connection connection = admin()) {
            assertEquals(1, insertBatchConversation(connection, conversation, UNIT));
        }
        try (Connection connection = app()) {
            scope(connection, TENANT.toString(), COMMUNITY.toString());
            assertEquals(1, scalar(connection, "SELECT count(*) FROM conversation WHERE id=?", conversation));
            scope(connection, TENANT.toString(), OTHER_COMMUNITY.toString());
            assertEquals(0, scalar(connection, "SELECT count(*) FROM conversation WHERE id=?", conversation));
            assertEquals(0, execute(connection,
                    "UPDATE conversation SET status='RESOLVED' WHERE id=?", conversation));
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> insertBatchConversation(connection, UUID.randomUUID(), OTHER_UNIT)).getSQLState());
            scope(connection, "", "");
            assertEquals(0, scalar(connection, "SELECT count(*) FROM conversation WHERE id=?", conversation));
        }
    }

    @Test
    void approvalRequesterTypeDefaultsToSystemAndRejectsUnknownValues() throws SQLException {
        try (Connection connection = admin()) {
            execute(connection, "INSERT INTO approval_request(id,tenant_id,community_id,action_type,target_type,"
                            + "target_id,target_summary,target_version,risk_level,requires_role003,requester_id,"
                            + "requester_name,reason,expires_at) VALUES(?,?,?,'COLLECTION_LETTER_SEND',"
                            + "'collectionTask',?,?,1,'L2',true,?,?,'测试',now()+interval '1 day')",
                    APPROVAL, TENANT, COMMUNITY, UUID.randomUUID(), "测试审批", UUID.randomUUID(), "财务");
            assertEquals("SYSTEM", queryString(connection,
                    "SELECT requester_type FROM approval_request WHERE id=?", APPROVAL));
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "UPDATE approval_request SET requester_type='ROBOT' WHERE id=?", APPROVAL)).getSQLState());
            assertEquals(1, execute(connection,
                    "UPDATE approval_request SET requester_type='STAFF' WHERE id=?", APPROVAL));
        }
    }

    private static int insertBatchConversation(Connection connection, UUID id, UUID unit) throws SQLException {
        return execute(connection, "INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,version,source,source_batch_id,source_item_id) VALUES(?,?,?,?,?,"
                        + "'WAITING_OWNER','AGENT_ACTIVE',0,'COLLECTION_REMINDER',?,?)",
                id, TENANT, COMMUNITY, OWNER, unit, UUID.randomUUID(), UUID.randomUUID());
    }

    private static void scope(Connection connection, String tenant, String community) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id',?,false),"
                + "set_config('app.community_id',?,false)")) {
            statement.setString(1, tenant);
            statement.setString(2, community);
            statement.execute();
        }
    }

    private static int execute(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement.executeUpdate();
        }
    }

    private static int scalar(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());
                return result.getInt(1);
            }
        }
    }

    private static String queryString(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());
                return result.getString(1);
            }
        }
    }

    private static Connection admin() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection app() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }
}
