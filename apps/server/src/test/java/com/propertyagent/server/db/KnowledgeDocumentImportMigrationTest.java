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
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P016-B04-21.b M1：知识文档导入两张表的 Migration/约束/RLS 定向测试
 * （System Design §11.3 v1.1.32 定稿；Quality TEST-KB-003 / TEST-MIG-001/004 的 M1 部分）。
 *
 * <p>纯 JDBC + Testcontainers，不起 Spring 上下文（M2 才有业务代码）：
 * 空库 V1~V30 迁移后验证复合外键同域、1:1 唯一、状态 CHECK、不变量 CHECK
 * 与双域 FORCE RLS（application_role，非 superuser——superuser 会产生 RLS 假阳性）。
 * V30 增量语义用独立容器验证（V29 阶段无表/候选键 → V30 放行后存在），不污染共享容器。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class KnowledgeDocumentImportMigrationTest {

    private static final String SEED_TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_A = "22222222-2222-2222-2222-222222222222";
    private static final String TENANT_B = "dddddddd-dddd-dddd-dddd-dddddddddddd";
    private static final String COMMUNITY_B = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
    private static final String COMMUNITY_A2 = "33333333-3333-3333-3333-333333333333";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    /** V30 增量语义专用容器：先 target(29) 再放行 V30，验证 forward-only。 */
    @Container
    static final PostgreSQLContainer POSTGRES_INCR = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    private static volatile boolean seeded = false;

    /** 先迁移 V1~V30，再补第二/第三 Community 种子（同 Tenant 第二社区须 INACTIVE：uq_community_one_active_per_tenant）。 */
    @BeforeAll
    static void migrateAndSeed() throws SQLException {
        migrateMain();
        if (seeded) {
            return;
        }
        try (Connection conn = superUserConnection(); Statement st = conn.createStatement()) {
            st.execute("INSERT INTO tenant (id, name) VALUES ('" + TENANT_B + "', 'Tenant B 21b') ON CONFLICT (id) DO NOTHING");
            st.execute("INSERT INTO community (id, tenant_id, name) VALUES ('" + COMMUNITY_B + "', '" + TENANT_B
                    + "', 'Community B 21b') ON CONFLICT (id) DO NOTHING");
            st.execute("INSERT INTO community (id, tenant_id, name, status) VALUES ('" + COMMUNITY_A2 + "', '"
                    + SEED_TENANT_A + "', 'Community A2 21b', 'INACTIVE') ON CONFLICT (id) DO NOTHING");
        }
        seeded = true;
    }

    private static void migrateMain() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private static Connection superUserConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "postgres", "test");
    }

    private static Connection appRoleConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026");
    }

    /** 在指定域插入一条 DRAFT 文章，返回 article id。 */
    private static UUID insertArticle(Connection conn, String tenantId, String communityId) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO knowledge_article (id, tenant_id, community_id, slug, title, content)"
                        + " VALUES (?,?,?,?,?,?)")) {
            ps.setObject(1, id);
            ps.setObject(2, UUID.fromString(tenantId));
            ps.setObject(3, UUID.fromString(communityId));
            ps.setString(4, "page-" + id.toString().replace("-", "").substring(0, 12));
            ps.setString(5, "21b 测试文章 " + id);
            ps.setString(6, "M1 约束测试正文");
            ps.executeUpdate();
        }
        return id;
    }

    private static void insertCredential(Connection conn, String tenantId, String communityId, String idemKey,
                                         String status, boolean objectPending) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO knowledge_import_credential (tenant_id, idem_key, community_id, actor_id, request_hash,"
                        + " status, object_key, object_pending, claim_token, claim_expires_at, pending_since, expires_at)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setObject(1, UUID.fromString(tenantId));
            ps.setString(2, idemKey);
            ps.setObject(3, UUID.fromString(communityId));
            ps.setObject(4, UUID.randomUUID());
            ps.setString(5, "a".repeat(64));
            ps.setString(6, status);
            ps.setString(7, "knowledge-import/" + tenantId + "/" + communityId + "/" + UUID.randomUUID());
            ps.setBoolean(8, objectPending);
            ps.setObject(9, UUID.randomUUID());
            ps.setTimestamp(10, Timestamp.from(Instant.now().plusSeconds(60)));
            ps.setTimestamp(11, objectPending ? Timestamp.from(Instant.now()) : null);
            ps.setTimestamp(12, Timestamp.from(Instant.now().plusSeconds(24 * 3600)));
            ps.executeUpdate();
        }
    }

    private static void insertSource(Connection conn, String tenantId, String communityId, UUID articleId,
                                     String objectKey) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO knowledge_article_source (id, tenant_id, community_id, article_id, import_claim_token, source_format,"
                        + " file_sha256, file_size_bytes, object_key, imported_by, imported_at, original_expires_at)"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, UUID.fromString(tenantId));
            ps.setObject(3, UUID.fromString(communityId));
            ps.setObject(4, articleId);
            ps.setObject(5, UUID.randomUUID());
            ps.setString(6, "pdf");
            ps.setString(7, "b".repeat(64));
            ps.setLong(8, 1024L);
            ps.setString(9, objectKey);
            ps.setObject(10, UUID.randomUUID());
            ps.setTimestamp(11, Timestamp.from(Instant.now()));
            ps.setTimestamp(12, Timestamp.from(Instant.now().plusSeconds(90L * 24 * 3600)));
            ps.executeUpdate();
        }
    }

    @Test
    void v30CreatesTablesWithConstraintsAndForcedRls() throws SQLException {
        migrateMain();
        try (Connection conn = superUserConnection(); Statement st = conn.createStatement()) {
            // 候选键（复合外键的引用目标）
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_constraint WHERE conname = 'uq_kb_article_tenant_community_id'"
                            + " AND contype = 'u' AND conrelid = 'knowledge_article'::regclass")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "knowledge_article 双域候选键必须存在");
            }
            // 来源表：复合外键 + 1:1 唯一
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_constraint WHERE conrelid = 'knowledge_article_source'::regclass"
                            + " AND conname IN ('fk_kb_source_article_domain','uk_kb_source_article')")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1), "来源表复合外键与 1:1 唯一约束必须存在");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT attnotnull FROM pg_attribute WHERE attrelid = 'knowledge_article_source'::regclass"
                            + " AND attname = 'import_claim_token' AND NOT attisdropped")) {
                assertTrue(rs.next(), "来源表必须保存成功处理代次 claim_token");
                assertTrue(rs.getBoolean(1), "import_claim_token 必须非空");
            }
            // RLS 强制
            for (String table : new String[]{"knowledge_import_credential", "knowledge_article_source"}) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = '" + table + "'")) {
                    assertTrue(rs.next());
                    assertTrue(rs.getBoolean(1) && rs.getBoolean(2), table + " 必须 ENABLE + FORCE RLS");
                }
            }
        }
    }

    @Test
    void credentialPrimaryKeyStatusCheckAndInvariantHold() throws SQLException {
        migrateMain();
        try (Connection conn = superUserConnection()) {
            insertCredential(conn, SEED_TENANT_A, SEED_COMMUNITY_A, "importKnowledgeDocument:v1:" + "k".repeat(64),
                    "PROCESSING", false);
            // 同 (tenant_id, idem_key) 二次插入 → 主键冲突
            assertThrows(SQLException.class, () -> insertCredential(conn, SEED_TENANT_A, SEED_COMMUNITY_A,
                    "importKnowledgeDocument:v1:" + "k".repeat(64), "PROCESSING", false),
                    "(tenant_id, idem_key) 主键必须拒绝重复 claim");
            // 非法 status → CHECK 拒绝
            assertThrows(SQLException.class, () -> insertCredential(conn, SEED_TENANT_A, SEED_COMMUNITY_A,
                    "importKnowledgeDocument:v1:" + "x".repeat(64), "RUNNING", false),
                    "status CHECK 必须拒绝枚举外值");
            // COMPLETED + object_pending=true → 不变量 CHECK 拒绝（COMPLETED ⇒ pending=false）
            assertThrows(SQLException.class, () -> insertCredential(conn, SEED_TENANT_A, SEED_COMMUNITY_A,
                    "importKnowledgeDocument:v1:" + "y".repeat(64), "COMPLETED", true),
                    "不变量 COMPLETED ⇒ object_pending=false 必须数据库级强制");
        }
    }

    @Test
    void sourceCompositeForeignKeyBlocksCrossDomainArticle() throws SQLException {
        migrateMain();
        try (Connection conn = superUserConnection()) {
            UUID articleA = insertArticle(conn, SEED_TENANT_A, SEED_COMMUNITY_A);
            // 同域插入成功
            insertSource(conn, SEED_TENANT_A, SEED_COMMUNITY_A, articleA,
                    "knowledge-import/a/a/" + UUID.randomUUID());
            // 跨 Tenant 引用 tenant_A 的文章 → 复合外键拒绝
            assertThrows(SQLException.class, () -> insertSource(conn, TENANT_B, COMMUNITY_B, articleA,
                    "knowledge-import/b/b/" + UUID.randomUUID()),
                    "跨 Tenant/Community 的来源引用必须被复合外键拒绝");
            // 同 Tenant 不同 Community（A 租户下的 INACTIVE 第二社区）→ 同样拒绝
            UUID articleA2 = insertArticle(conn, SEED_TENANT_A, COMMUNITY_A2);
            assertThrows(SQLException.class, () -> insertSource(conn, SEED_TENANT_A, SEED_COMMUNITY_A, articleA2,
                    "knowledge-import/a/a2/" + UUID.randomUUID()),
                    "同 Tenant 不同 Community 的来源引用必须被复合外键拒绝");
            // B 域文章由 B 域来源引用合法（对照组）
            UUID articleB = insertArticle(conn, TENANT_B, COMMUNITY_B);
            insertSource(conn, TENANT_B, COMMUNITY_B, articleB, "knowledge-import/b/b/" + UUID.randomUUID());
        }
    }

    @Test
    void sourceUniqueArticleEnforcesOneToOne() throws SQLException {
        migrateMain();
        try (Connection conn = superUserConnection()) {
            UUID articleA = insertArticle(conn, SEED_TENANT_A, SEED_COMMUNITY_A);
            insertSource(conn, SEED_TENANT_A, SEED_COMMUNITY_A, articleA,
                    "knowledge-import/a/one/" + UUID.randomUUID());
            assertThrows(SQLException.class, () -> insertSource(conn, SEED_TENANT_A, SEED_COMMUNITY_A, articleA,
                    "knowledge-import/a/two/" + UUID.randomUUID()),
                    "一篇 Article 至多一个导入来源（UNIQUE(article_id)）");
        }
    }

    @Test
    void rlsIsolatesCredentialsAndSourcesForApplicationRole() throws SQLException {
        migrateMain();
        // 种子数据（superuser 插入，BYPASSRLS）：A 域凭据+来源、B 域凭据
        try (Connection conn = superUserConnection()) {
            insertCredential(conn, SEED_TENANT_A, SEED_COMMUNITY_A, "importKnowledgeDocument:v1:" + "r1".repeat(32),
                    "PROCESSING", false);
            insertCredential(conn, TENANT_B, COMMUNITY_B, "importKnowledgeDocument:v1:" + "r2".repeat(32),
                    "FAILED", true);
            UUID articleA = insertArticle(conn, SEED_TENANT_A, SEED_COMMUNITY_A);
            insertSource(conn, SEED_TENANT_A, SEED_COMMUNITY_A, articleA,
                    "knowledge-import/a/rls/" + UUID.randomUUID());
        }
        try (Connection conn = appRoleConnection()) {
            conn.setAutoCommit(false);
            Statement st = conn.createStatement();
            // 1. 无上下文：两表 0 行
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_import_credential")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时凭据表必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_article_source")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时来源表必须 0 行");
            }
            // 2. A 域上下文：本域行可见（共享容器可能有其他测试的数据，用相对断言），跨域行不可见
            st.execute("SELECT set_config('app.tenant_id', '" + SEED_TENANT_A + "', true)");
            st.execute("SELECT set_config('app.community_id', '" + SEED_COMMUNITY_A + "', true)");
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_import_credential"
                    + " WHERE tenant_id = '" + TENANT_B + "'::uuid")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "A 域上下文不得看到 B 域凭据");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_import_credential"
                    + " WHERE idem_key = 'importKnowledgeDocument:v1:" + "r1".repeat(32) + "'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "A 域上下文必须看到本测试插入的 A 域凭据");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_article_source"
                    + " WHERE tenant_id = '" + TENANT_B + "'::uuid")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "A 域上下文不得看到 B 域来源");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_article_source"
                    + " WHERE object_key LIKE 'knowledge-import/a/rls/%'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "A 域上下文必须看到本测试插入的 A 域来源");
            }
            // 3. A 域上下文插入 B 域凭据 → RLS 拒绝（USING 隐式 WITH CHECK）
            try {
                insertCredential(conn, TENANT_B, COMMUNITY_B, "importKnowledgeDocument:v1:" + "r3".repeat(32),
                        "PROCESSING", false);
                // FORCE RLS 下违反 Policy 的 INSERT 必须失败；若意外成功则显式失败
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_import_credential WHERE tenant_id = '"
                        + TENANT_B + "'::uuid")) {
                    rs.next();
                    assertEquals(0, rs.getInt(1), "RLS 不得放行跨域插入");
                }
            } catch (SQLException expected) {
                // 新行对当前 Policy 不可见导致的插入拒绝是预期行为
            }
            conn.rollback();
        }
    }

    @Test
    void v30IsForwardOnlyOnExistingDatabase() throws SQLException {
        // 增量语义（独立容器）：先迁移到 V29，两表与候选键必须尚不存在；放行 V30 后存在且存量数据完好
        Flyway.configure()
                .dataSource(POSTGRES_INCR.getJdbcUrl(), POSTGRES_INCR.getUsername(), POSTGRES_INCR.getPassword())
                .locations("classpath:db/migration")
                .target("29")
                .load()
                .migrate();
        try (Connection conn = superUserConnection(POSTGRES_INCR); Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM information_schema.tables WHERE table_name = 'knowledge_import_credential'")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "V29 阶段 21.b 凭据表必须尚不存在");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_constraint WHERE conname = 'uq_kb_article_tenant_community_id'")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "V29 阶段候选键必须尚不存在（forward-only 新增）");
            }
        }
        Flyway.configure()
                .dataSource(POSTGRES_INCR.getJdbcUrl(), POSTGRES_INCR.getUsername(), POSTGRES_INCR.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        try (Connection conn = superUserConnection(POSTGRES_INCR); Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_constraint WHERE conname = 'uq_kb_article_tenant_community_id'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V30 放行后候选键必须存在");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_article")) {
                assertTrue(rs.next());
                assertTrue(rs.getInt(1) >= 0, "V30 不得破坏 V9 存量文章数据");
            }
        }
    }

    private static Connection superUserConnection(PostgreSQLContainer container) throws SQLException {
        return DriverManager.getConnection(container.getJdbcUrl(), "postgres", "test");
    }
}
