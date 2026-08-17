package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Migration 测试（Quality Spec §11）：TEST-MIG-001 空库升级 + TEST-MIG-004 RLS 校验。
 *
 * <p>Testcontainers 启动 PostgreSQL 18 空库，Flyway 执行全部 Migration 后断言：
 * 结构与种子一致、三角色与权限边界、FORCE RLS 生效、application_role 无法绕过 RLS、
 * agent_role 无法连接业务库（ADR-009 §6）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class MigrationTest {

    /** 与 V3 种子一致的固定 ID。 */
    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @Test
    void emptyDatabaseMigratesSuccessfully() {
        MigrateResult result = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();

        assertEquals(7, result.migrationsExecuted, "V1~V7 全部执行");
        for (MigrationInfo info : Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .info().all()) {
            assertNotNull(info.getVersion(), "迁移记录版本号非空");
        }
    }

    @Test
    void tablesAndRolesCreated() throws SQLException {
        migrate();

        try (Connection conn = superUserConnection();
             Statement st = conn.createStatement()) {
            assertTableExists(st, "tenant");
            assertTableExists(st, "community");
            assertTableExists(st, "spring_session");
            assertTableExists(st, "spring_session_attributes");
            assertTableExists(st, "internal_account");
            assertTableExists(st, "role_assignment");
            assertTableExists(st, "owner_contact");
            assertTableExists(st, "owner_account");
            assertTableExists(st, "building");
            assertTableExists(st, "property_unit");
            assertTableExists(st, "owner_contact_unit");
            assertTableExists(st, "property_owner_binding");
            assertTableExists(st, "import_batch");
            assertTableExists(st, "import_error");
            assertTableExists(st, "workflow_task");
            assertTableExists(st, "idempotency_record");

            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_roles WHERE rolname IN "
                            + "('application_role', 'migration_role', 'agent_role')")) {
                assertTrue(rs.next());
                assertEquals(3, rs.getInt(1), "三角色必须存在");
            }

            assertRlsForced(st, "tenant");
            assertRlsForced(st, "community");
            assertRlsForced(st, "internal_account");
            assertRlsForced(st, "role_assignment");
            assertRlsForced(st, "owner_contact");
            assertRlsForced(st, "owner_account");
            assertRlsForced(st, "building");
            assertRlsForced(st, "property_unit");
            assertRlsForced(st, "owner_contact_unit");
            assertRlsForced(st, "property_owner_binding");
            // V7：import_error/import_batch/idempotency_record 强制 RLS；workflow_task 为
            // 基础设施表不启用 RLS（P003-M2-3 发现 4：Worker 跨租户领取）
            assertRlsForced(st, "import_batch");
            assertRlsForced(st, "import_error");
            assertRlsForced(st, "idempotency_record");

            // workflow_task 明确不启用 RLS（负向断言：允许 Worker 跨租户领取）
            try (ResultSet rs = st.executeQuery(
                    "SELECT relrowsecurity, relforcerowsecurity FROM pg_class "
                            + "WHERE relname = 'workflow_task'")) {
                assertTrue(rs.next(), "workflow_task 必须存在");
                assertFalse(rs.getBoolean(1), "workflow_task 必须不启用 RLS");
                assertFalse(rs.getBoolean(2), "workflow_task 必须不 FORCE RLS");
            }

            try (ResultSet rs = st.executeQuery(
                    "SELECT username FROM internal_account WHERE username = 'seed-admin'")) {
                assertTrue(rs.next(), "V5 种子管理员必须存在");
            }

            // TEST-MIG-003：V6 唯一约束与部分唯一索引（房屋编号 Community 唯一、手机号 Tenant 唯一、
            // 楼栋名/编码 Community 唯一、同房屋同刻唯一主要缴费责任人）
            assertUniqueIndex(st, "uq_building_name_community");
            assertUniqueIndex(st, "uq_building_code_community");
            assertUniqueIndex(st, "uq_unit_name_community");
            assertUniqueIndex(st, "uq_owner_contact_phone_tenant");
            assertUniqueIndex(st, "uq_owner_account_phone_tenant");
            assertUniqueIndex(st, "uq_contact_unit");
            assertPartialUniqueIndex(st, "uq_binding_primary_payer");

            // TEST-MIG-003（V7）：幂等记录复合主键 (tenant_id, key)
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_constraint WHERE conname = 'idempotency_record_pkey'"
                            + " AND contype = 'p'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "idempotency_record 复合主键必须存在");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid "
                            + "WHERE c.relname = 'idempotency_record_pkey'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    void applicationRoleCannotBypassRls() throws SQLException {
        migrate();

        try (Connection conn = appRoleConnection()) {
            // 事务局部上下文（System Design §7.2）：set_config 必须与查询同事务，
            // 模拟真实业务事务；JDBC autocommit 下独立语句无法保留事务变量。
            conn.setAutoCommit(false);
            Statement st = conn.createStatement();

            // 1. 未设置租户上下文：无任何可见行
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM tenant")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置 app.tenant_id 时 tenant 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM community")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 community 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM internal_account")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 internal_account 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM role_assignment")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 role_assignment 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM import_batch")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 import_batch 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM idempotency_record")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 idempotency_record 必须 0 行");
            }
            conn.commit();

            // 2. 设置本租户上下文：可见种子行
            setContext(st, SEED_TENANT_ID, SEED_COMMUNITY_ID);
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM tenant")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "本租户可见种子 Tenant");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM community")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "本租户可见种子 Community");
            }
            conn.commit();

            // 3. 跨租户 ID：0 行（AC-003 / TEST-MIG-004 负向）
            setContext(st, "99999999-9999-9999-9999-999999999999", SEED_COMMUNITY_ID);
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM tenant")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "跨租户必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM internal_account")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "跨租户 internal_account 必须 0 行");
            }
            conn.commit();
            setContext(st, SEED_TENANT_ID, "99999999-9999-9999-9999-999999999999");
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM community")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "跨 Community 必须 0 行");
            }
            conn.commit();

            st.close();
        }
    }

    @Test
    void agentRoleCannotConnectBusinessDatabase() throws SQLException {
        migrate();
        assertThrows(SQLException.class, () -> {
            try (Connection ignored = DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), "agent_role", "agent_placeholder_2026")) {
                // 不应到达这里
            }
        }, "agent_role 必须无法连接 property_app（ADR-009 §6）");
    }

    private static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private static Connection superUserConnection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection appRoleConnection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }

    private static void setContext(Statement st, String tenantId, String communityId) throws SQLException {
        st.execute("SELECT set_config('app.tenant_id', '" + tenantId + "', true)");
        st.execute("SELECT set_config('app.community_id', '" + communityId + "', true)");
    }

    private static void assertTableExists(Statement st, String table) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT to_regclass('public." + table + "')")) {
            assertTrue(rs.next());
            assertNotNull(rs.getObject(1), "表 " + table + " 必须存在");
        }
    }

    private static void assertRlsForced(Statement st, String table) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT relrowsecurity, relforcerowsecurity FROM pg_class "
                        + "WHERE relname = '" + table + "'")) {
            assertTrue(rs.next(), "表 " + table + " 必须存在");
            assertTrue(rs.getBoolean(1), table + " 必须 ENABLE ROW LEVEL SECURITY");
            assertTrue(rs.getBoolean(2), table + " 必须 FORCE ROW LEVEL SECURITY");
        }
    }

    private static void assertUniqueIndex(Statement st, String index) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT i.indisunique FROM pg_index i "
                        + "JOIN pg_class c ON c.oid = i.indexrelid "
                        + "WHERE c.relname = '" + index + "'")) {
            assertTrue(rs.next(), "唯一索引 " + index + " 必须存在");
            assertTrue(rs.getBoolean(1), index + " 必须是唯一索引");
        }
    }

    /** 部分唯一索引（INV-003）：indexpred 非空。 */
    private static void assertPartialUniqueIndex(Statement st, String index) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT i.indisunique, i.indpred FROM pg_index i "
                        + "JOIN pg_class c ON c.oid = i.indexrelid "
                        + "WHERE c.relname = '" + index + "'")) {
            assertTrue(rs.next(), "部分唯一索引 " + index + " 必须存在");
            assertTrue(rs.getBoolean(1), index + " 必须是唯一索引");
            assertNotNull(rs.getObject(2), index + " 必须是部分索引（带 WHERE 谓词）");
        }
    }
}
