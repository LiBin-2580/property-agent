package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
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

/** V33真实数据库增量升级、结果约束、复合外键和应用角色双域RLS。 */
@Testcontainers(disabledWithoutDocker = true)
class CollectionReminderBatchMigrationTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ACTOR = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID OTHER_COMMUNITY = UUID.randomUUID();
    private static final UUID OTHER_TENANT = UUID.randomUUID();
    private static final UUID OTHER_TENANT_COMMUNITY = UUID.randomUUID();
    private static final UUID TASK = UUID.randomUUID();
    private static int incrementalCount;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @BeforeAll
    static void upgradeWithLegacyTask() throws SQLException {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").target("32").load().migrate();
        UUID building = UUID.randomUUID();
        UUID unit = UUID.randomUUID();
        UUID contact = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID bill = UUID.randomUUID();
        try (Connection connection = admin()) {
            execute(connection, "INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'DISABLED')",
                    OTHER_COMMUNITY, TENANT, "27d迁移同租户另一社区");
            execute(connection, "INSERT INTO tenant(id,name) VALUES(?,?)", OTHER_TENANT, "27d迁移另一租户");
            execute(connection, "INSERT INTO community(id,tenant_id,name) VALUES(?,?,?)",
                    OTHER_TENANT_COMMUNITY, OTHER_TENANT, "27d迁移另一租户社区");
            execute(connection, "INSERT INTO building(id,tenant_id,community_id,name) VALUES(?,?,?,?)",
                    building, TENANT, COMMUNITY, "27d迁移测试楼栋");
            execute(connection, "INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area) "
                    + "VALUES(?,?,?,?,?,100)", unit, TENANT, COMMUNITY, building, "27d迁移测试房屋");
            execute(connection, "INSERT INTO owner_contact(id,tenant_id,community_id,name,phone) VALUES(?,?,?,?,?)",
                    contact, TENANT, COMMUNITY, "迁移合成联系人", "13900002733");
            execute(connection, "INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash) "
                    + "VALUES(?,?,?,?,?,?)", owner, TENANT, COMMUNITY, contact, "13900002733", "synthetic-unused");
            execute(connection, "INSERT INTO bill(id,tenant_id,community_id,unit_id,fee_type,amount,paid_amount,"
                    + "unpaid_amount,period_start,period_end,due_date,status,no) "
                    + "VALUES(?,?,?,?,'PROPERTY_FEE',100,0,100,'2026-01-01','2026-01-31',"
                    + "'2026-02-01','CONFIRMED_UNPAID','SYN-MIG-27D')", bill, TENANT, COMMUNITY, unit);
            execute(connection, "INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,"
                    + "owner_account_id,current_stage,source) VALUES(?,?,?,?,?,?,7,'MANUAL')",
                    TASK, TENANT, COMMUNITY, bill, unit, owner);
        }
        incrementalCount = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate().migrationsExecuted;
    }

    @Test
    void incrementalUpgradePreservesExistingTaskAndEnablesForceRls() throws SQLException {
        assertEquals(15, incrementalCount, "从 V32 升级时完整执行 V33 至 V47");
        try (Connection connection = admin()) {
            assertEquals(1, scalar(connection, "SELECT count(*) FROM flyway_schema_history WHERE success "
                    + "AND version='44' AND script='V44__staff_finance_demo_conversation.sql'"));
            assertEquals(1, scalar(connection, "SELECT count(*) FROM collection_task WHERE id=? "
                    + "AND current_stage=7 AND source='MANUAL' AND status='ACTIVE'", TASK));
            assertEquals(2, scalar(connection, "SELECT count(*) FROM pg_class WHERE relname IN "
                    + "('collection_reminder_batch','collection_reminder_batch_item') "
                    + "AND relrowsecurity AND relforcerowsecurity"));
        }
    }

    @Test
    void applicationRoleCannotReadOrWriteOtherTenantOrCommunity() throws SQLException {
        UUID batch = UUID.randomUUID();
        try (Connection connection = admin()) {
            insertBatch(connection, batch, TENANT, COMMUNITY, null);
            insertPending(connection, batch, TENANT, COMMUNITY);
        }
        try (Connection connection = app()) {
            scope(connection, TENANT, COMMUNITY);
            assertEquals(1, scalar(connection, "SELECT count(*) FROM collection_reminder_batch WHERE id=?", batch));
            assertEquals(1, scalar(connection, "SELECT count(*) FROM collection_reminder_batch_item WHERE batch_id=?", batch));
            scope(connection, TENANT, OTHER_COMMUNITY);
            assertEquals(0, scalar(connection, "SELECT count(*) FROM collection_reminder_batch WHERE id=?", batch));
            assertEquals(0, scalar(connection, "SELECT count(*) FROM collection_reminder_batch_item WHERE batch_id=?", batch));
            assertEquals(0, execute(connection, "UPDATE collection_reminder_batch_item SET reason_code='OTHER' WHERE batch_id=?", batch));
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> insertBatch(connection, UUID.randomUUID(), TENANT, COMMUNITY, null)).getSQLState());
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> insertPending(connection, batch, TENANT, COMMUNITY)).getSQLState());
            scope(connection, OTHER_TENANT, OTHER_TENANT_COMMUNITY);
            assertEquals(0, scalar(connection, "SELECT count(*) FROM collection_reminder_batch WHERE id=?", batch));
            assertEquals(0, scalar(connection, "SELECT count(*) FROM collection_reminder_batch_item WHERE batch_id=?", batch));
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> insertBatch(connection, UUID.randomUUID(), TENANT, COMMUNITY, null)).getSQLState());
            try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id','',false)")) {
                statement.execute();
            }
            assertEquals(0, scalar(connection, "SELECT count(*) FROM collection_reminder_batch WHERE id=?", batch));
        }
    }

    @Test
    void compositeForeignKeysRejectCrossDomainTaskBatchAndParent() throws SQLException {
        try (Connection connection = admin()) {
            UUID batch = UUID.randomUUID();
            insertBatch(connection, batch, TENANT, COMMUNITY, null);
            assertEquals("23503", assertThrows(SQLException.class,
                    () -> insertPending(connection, batch, TENANT, OTHER_COMMUNITY)).getSQLState(),
                    "即使BYPASSRLS也不能把别社区的批次关联到项");
            UUID otherBatch = UUID.randomUUID();
            insertBatch(connection, otherBatch, TENANT, OTHER_COMMUNITY, null);
            assertEquals("23503", assertThrows(SQLException.class,
                    () -> insertPending(connection, otherBatch, TENANT, OTHER_COMMUNITY)).getSQLState(),
                    "任务必须与项同双域");
            assertEquals("23503", assertThrows(SQLException.class,
                    () -> insertBatch(connection, UUID.randomUUID(), TENANT, OTHER_COMMUNITY, batch)).getSQLState(),
                    "重试父批次必须同双域");
        }
    }

    @Test
    void resultConstraintsRejectInventedSuccessAndInvalidStages() throws SQLException {
        try (Connection connection = admin()) {
            UUID batch = UUID.randomUUID();
            insertBatch(connection, batch, TENANT, COMMUNITY, null);
            insertPending(connection, batch, TENANT, COMMUNITY);
            for (String change : new String[] {
                    "stage=2", "status='DELIVERED'", "processed_at=now()",
                    "status='SENT',processed_at=now()",
                    "status='AWAITING_APPROVAL',processed_at=now()",
                    "status='FAILED',processed_at=now()",
                    "status='SKIPPED',processed_at=now()"}) {
                assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                        "UPDATE collection_reminder_batch_item SET " + change + " WHERE batch_id=?", batch)).getSQLState());
            }
            assertEquals(1, execute(connection, "UPDATE collection_reminder_batch_item SET status='SKIPPED',"
                    + "reason_code='TASK_PAUSED',processed_at=now() WHERE batch_id=?", batch));
            UUID reminder = UUID.randomUUID();
            UUID message = UUID.randomUUID();
            UUID approval = UUID.randomUUID();
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "UPDATE collection_reminder_batch_item SET status='SENT',stage=7,reminder_id=?,message_id=?,"
                            + "approval_id=?,processed_at=now() WHERE batch_id=?",
                    reminder, message, approval, batch)).getSQLState(), "SENT不得携带审批ID");
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "UPDATE collection_reminder_batch_item SET status='SENT',stage=NULL,reminder_id=?,message_id=?,"
                            + "processed_at=now() WHERE batch_id=?",
                    reminder, message, batch)).getSQLState(), "SENT必须带stage");
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "UPDATE collection_reminder_batch_item SET status='AWAITING_APPROVAL',stage=30,reminder_id=?,"
                            + "approval_id=?,message_id=?,processed_at=now() WHERE batch_id=?",
                    reminder, approval, message, batch)).getSQLState(), "AWAITING_APPROVAL不得携带消息ID");
            assertEquals(1, execute(connection, "UPDATE collection_reminder_batch_item SET status='PENDING',stage=7,"
                    + "reason_code=NULL,processed_at=NULL,reminder_id=NULL,approval_id=NULL,message_id=NULL WHERE batch_id=?",
                    batch));
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "UPDATE collection_reminder_batch_item SET reminder_id=? WHERE batch_id=?",
                    reminder, batch)).getSQLState(), "PENDING不得提前写结果ID");
            assertEquals("23514", assertThrows(SQLException.class, () -> execute(connection,
                    "UPDATE collection_reminder_batch SET status='COMPLETED' WHERE id=?", batch)).getSQLState());
        }
    }

    private static void insertBatch(Connection connection, UUID id, UUID tenant, UUID community, UUID parent)
            throws SQLException {
        execute(connection, "INSERT INTO collection_reminder_batch(id,tenant_id,community_id,created_by,key_hash,"
                        + "request_hash,parent_batch_id) VALUES(?,?,?,?,?,?,?)", id, tenant, community, ACTOR,
                id.toString().replace("-", "") + "a".repeat(32), "b".repeat(64), parent);
    }

    private static void insertPending(Connection connection, UUID batch, UUID tenant, UUID community) throws SQLException {
        execute(connection, "INSERT INTO collection_reminder_batch_item(tenant_id,community_id,batch_id,task_id,stage) "
                + "VALUES(?,?,?,?,7)", tenant, community, batch, TASK);
    }

    private static void scope(Connection connection, UUID tenant, UUID community) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.tenant_id',?,false),"
                + "set_config('app.community_id',?,false)")) {
            statement.setString(1, tenant.toString());
            statement.setString(2, community.toString());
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

    private static Connection admin() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection app() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }
}
