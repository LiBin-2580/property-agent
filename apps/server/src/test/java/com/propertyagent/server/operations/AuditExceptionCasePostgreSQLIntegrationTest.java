package com.propertyagent.server.operations;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEST-OPS-006（数据库层）：V29 唯一约束、复合外键、FORCE RLS 与最小权限
 * （P016-B02-C05，真实 PostgreSQL + application_role）。
 */
@Testcontainers(disabledWithoutDocker = true)
class AuditExceptionCasePostgreSQLIntegrationTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID ACCOUNT_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1");
    private static final UUID ACCOUNT_B = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa2");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        try (Connection conn = admin()) {
            execute(conn, "INSERT INTO tenant(id,name) VALUES('" + TENANT_B + "','Tenant B') ON CONFLICT DO NOTHING");
            execute(conn, "INSERT INTO community(id,tenant_id,name) VALUES('" + COMMUNITY_B + "','" + TENANT_B
                    + "','Community B') ON CONFLICT DO NOTHING");
            insertAccount(conn, ACCOUNT_A, TENANT_A, COMMUNITY_A);
            insertAccount(conn, ACCOUNT_B, TENANT_B, COMMUNITY_B);
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void uniqueSourceEventRejected() throws SQLException {
        try (Connection conn = admin()) {
            UUID eventId = insertEvent(conn, TENANT_A, COMMUNITY_A);
            insertCase(conn, TENANT_A, COMMUNITY_A, eventId, ACCOUNT_A, "OPEN", null);

            assertThrows(SQLException.class,
                    () -> insertCase(conn, TENANT_A, COMMUNITY_A, eventId, ACCOUNT_A, "OPEN", null),
                    "同源事件第二个 Case 必须被唯一约束拒绝");
        }
    }

    @Test
    void crossDomainCompositeForeignKeyRejected() throws SQLException {
        try (Connection conn = admin()) {
            UUID foreignEvent = insertEvent(conn, TENANT_B, COMMUNITY_B);

            // Case 属于 Tenant A，却引用 Tenant B 的事件：复合外键必须拒绝
            assertThrows(SQLException.class,
                    () -> insertCase(conn, TENANT_A, COMMUNITY_A, foreignEvent, ACCOUNT_A, "OPEN", null));
        }
    }

    @Test
    void rlsHidesOtherTenantRowsWithoutContext() throws SQLException {
        try (Connection conn = admin()) {
            UUID eventA = insertEvent(conn, TENANT_A, COMMUNITY_A);
            insertCase(conn, TENANT_A, COMMUNITY_A, eventA, ACCOUNT_A, "OPEN", null);
            UUID eventB = insertEvent(conn, TENANT_B, COMMUNITY_B);
            insertCase(conn, TENANT_B, COMMUNITY_B, eventB, ACCOUNT_B, "OPEN", null);
        }

        try (Connection app = appRole()) {
            assertEquals(0L, countCases(app), "未设置上下文时 application_role 必须 0 行");
            setContext(app, TENANT_A, COMMUNITY_A);
            assertEquals(1L, countCases(app), "设置 Tenant A 上下文后只见本域 Case");
        }
    }

    @Test
    void applicationRoleCannotDeleteCase() throws SQLException {
        UUID caseId;
        try (Connection conn = admin()) {
            UUID eventId = insertEvent(conn, TENANT_A, COMMUNITY_A);
            caseId = insertCase(conn, TENANT_A, COMMUNITY_A, eventId, ACCOUNT_A, "OPEN", null);
        }
        try (Connection app = appRole()) {
            setContext(app, TENANT_A, COMMUNITY_A);
            SQLException ex = assertThrows(SQLException.class,
                    () -> execute(app, "DELETE FROM audit_exception_case WHERE id = '" + caseId + "'"),
                    "application_role 不得 DELETE Case");
            assertTrue(ex.getMessage().contains("permission denied") || ex.getSQLState().startsWith("42"));
        }
    }

    @Test
    void checkConstraintRejectsInProgressWithoutAssignee() throws SQLException {
        try (Connection conn = admin()) {
            UUID eventId = insertEvent(conn, TENANT_A, COMMUNITY_A);
            assertThrows(SQLException.class,
                    () -> insertCase(conn, TENANT_A, COMMUNITY_A, eventId, ACCOUNT_A, "IN_PROGRESS", null));
        }
    }

    @Test
    void checkConstraintRejectsClosedWithoutResolutionAndReason() throws SQLException {
        try (Connection conn = admin()) {
            UUID eventId = insertEvent(conn, TENANT_A, COMMUNITY_A);
            assertThrows(SQLException.class,
                    () -> execute(conn, "INSERT INTO audit_exception_case(id,tenant_id,community_id,"
                            + "source_audit_event_id,status,created_by_actor_id,created_at,updated_at,version) "
                            + "VALUES('" + UUID.randomUUID() + "','" + TENANT_A + "','" + COMMUNITY_A + "','"
                            + eventId + "','CLOSED','" + ACCOUNT_A + "',NOW(),NOW(),0)"),
                    "CLOSED 缺少 resolution/reason/closed 字段必须被拒绝");
        }
    }

    // ==================== Helpers ====================

    private static Connection admin() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection appRole() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }

    /** 测试直连无事务包裹，使用会话级 set_config 以便后续语句可见；生产代码由事务局部 GUC 注入。 */
    private static void setContext(Connection conn, UUID tenantId, UUID communityId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT set_config(?, ?, false)")) {
            ps.setString(1, "app.tenant_id");
            ps.setString(2, tenantId.toString());
            ps.execute();
            ps.setString(1, "app.community_id");
            ps.setString(2, communityId.toString());
            ps.execute();
        }
    }

    private static void execute(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static long countCases(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT count(*) FROM audit_exception_case")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void insertAccount(Connection conn, UUID accountId, UUID tenantId, UUID communityId)
            throws SQLException {
        execute(conn, "INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,"
                + "password_hash,status,version,created_at,updated_at) VALUES('" + accountId + "','" + tenantId
                + "','" + communityId + "','u-" + accountId + "','测试账号','x','ACTIVE',0,NOW(),NOW())");
    }

    private static UUID insertEvent(Connection conn, UUID tenantId, UUID communityId) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(conn, "INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,actor_type,"
                + "action,object_type,object_id,result,event_hash,created_at) VALUES('" + id + "','" + tenantId
                + "','" + communityId + "','AGENT',NOW(),'AGENT','TEST_ACTION','agent_run','" + UUID.randomUUID()
                + "','SUCCESS','" + hash(id) + "',NOW())");
        return id;
    }

    private static UUID insertCase(Connection conn, UUID tenantId, UUID communityId, UUID eventId,
                                   UUID accountId, String status, UUID assignee) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(conn, "INSERT INTO audit_exception_case(id,tenant_id,community_id,source_audit_event_id,status,"
                + "assignee_actor_id,created_by_actor_id,created_at,updated_at,version) VALUES('" + id + "','"
                + tenantId + "','" + communityId + "','" + eventId + "','" + status + "',"
                + (assignee == null ? "NULL" : "'" + assignee + "'") + ",'" + accountId + "',NOW(),NOW(),0)");
        return id;
    }

    private static String hash(UUID id) {
        return String.format("%064x", new BigInteger(id.toString().replace("-", ""), 16));
    }
}
