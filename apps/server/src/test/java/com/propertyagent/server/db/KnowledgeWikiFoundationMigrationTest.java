package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P018 V49 知识 Wiki 底座 Migration 测试。
 *
 * <p>覆盖：空库/存量增量升级、确定性存量回填（修订版 / 章节 / 摘要 / 受众 / 来源）、
 * I1/I2 部分唯一索引、I3 CHECK、I4 复合外键、I7 BEFORE UPDATE 触发器、
 * 全部新表 FORCE RLS 与 application_role 跨域隔离。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class KnowledgeWikiFoundationMigrationTest {

    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";
    private static final String TENANT_B = "dddddddd-dddd-dddd-dddd-dddddddddddd";
    private static final String COMMUNITY_B = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";

    private static final String[] NEW_TABLES = {
            "knowledge_article_version", "knowledge_section", "knowledge_citation",
            "knowledge_article_audience", "knowledge_link", "knowledge_source_document",
            "knowledge_article_source_link", "knowledge_outbound_setting",
            "knowledge_curation_job", "knowledge_gap", "knowledge_gap_occurrence"
    };

    /** 每个测试方法独享容器：V48 基线 → 回填断言不可与后续约束/RLS 测试共享数据。 */
    @Container
    final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    private static final UUID PUBLISHED_HEADING_ARTICLE =
            UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID PUBLISHED_PLAIN_ARTICLE =
            UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
    private static final UUID DRAFT_ARTICLE =
            UUID.fromString("aaaaaaaa-0000-0000-0000-000000000003");
    private static final UUID DISABLED_ARTICLE =
            UUID.fromString("aaaaaaaa-0000-0000-0000-000000000004");
    private static final UUID LONG_HEADING_ARTICLE =
            UUID.fromString("aaaaaaaa-0000-0000-0000-000000000005");

    private static final String HEADING_CONTENT = """
            # 小区装修管理

            总则说明段落。

            ## 装修申请

            申请人需提交材料。

            ### 材料清单

            - 身份证
            - 装修方案

            ## 施工时间

            工作日 9:00-18:00。
            """;

    private static String plainLongContent() {
        String paragraph = "业主应当按照管理规约按时缴纳物业费，逾期未缴的按约定承担违约责任。";
        StringBuilder one = new StringBuilder();
        while (one.length() < 350) {
            one.append(paragraph);
        }
        return one + "\n\n" + one + "\n\n" + one;
    }

    private static void seedLegacyData(String url, String user, String pass) throws SQLException {
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            st.execute("INSERT INTO tenant (id, name) VALUES ('" + TENANT_B + "', 'Tenant B')"
                    + " ON CONFLICT (id) DO NOTHING");
            st.execute("INSERT INTO community (id, tenant_id, name, status) VALUES ('" + COMMUNITY_B
                    + "', '" + TENANT_B + "', 'Community B', 'ACTIVE') ON CONFLICT (id) DO NOTHING");
        }
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO knowledge_article
                         (id, tenant_id, community_id, title, content, category, status, version,
                          published_at, published_by, created_by, created_at, updated_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?)
                     """)) {
            seedArticle(ps, PUBLISHED_HEADING_ARTICLE, "装修管理办法", HEADING_CONTENT,
                    "POLICY", "PUBLISHED", Instant.parse("2026-05-01T02:00:00Z"));
            seedArticle(ps, PUBLISHED_PLAIN_ARTICLE, "物业费缴纳说明", plainLongContent(),
                    "FAQ", "PUBLISHED", Instant.parse("2026-05-02T02:00:00Z"));
            seedArticle(ps, DRAFT_ARTICLE, "停车管理草案", "临时停车按照小时计费。",
                    null, "DRAFT", null);
            seedArticle(ps, DISABLED_ARTICLE, "旧版访客制度", "访客登记制度旧版本。",
                    "SOP", "DISABLED", Instant.parse("2026-04-01T02:00:00Z"));
            // VARCHAR(300) 边界：超长标题必须按 code point 截断而不是中断迁移。
            seedArticle(ps, LONG_HEADING_ARTICLE, "超长标题制度",
                    "# " + "长".repeat(400) + "\n\n正文。", "SOP", "PUBLISHED",
                    Instant.parse("2026-05-03T02:00:00Z"));
        }
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO knowledge_article_source
                         (id, tenant_id, community_id, article_id, import_claim_token, source_format,
                          file_sha256, file_size_bytes, object_key, imported_by, imported_at,
                          original_expires_at, cleanup_status, cleanup_attempts)
                     VALUES (?, ?, ?, ?, ?, 'pdf', ?, 1024, ?, ?, ?, ?, 'PENDING', 0)
                     """)) {
            UUID importedBy = UUID.randomUUID();
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, UUID.fromString(TENANT_A));
            ps.setObject(3, UUID.fromString(COMMUNITY_A));
            ps.setObject(4, PUBLISHED_HEADING_ARTICLE);
            ps.setObject(5, UUID.randomUUID());
            ps.setString(6, "a".repeat(64));
            ps.setString(7, "knowledge-import/" + TENANT_A + "/" + COMMUNITY_A + "/doc-1");
            ps.setObject(8, importedBy);
            ps.setTimestamp(9, Timestamp.from(Instant.parse("2026-05-01T02:00:00Z")));
            ps.setTimestamp(10, Timestamp.from(Instant.parse("2026-07-30T02:00:00Z")));
            ps.executeUpdate();
        }
    }

    private static void seedArticle(PreparedStatement ps, UUID id, String title, String content,
                                    String category, String status, Instant publishedAt) throws SQLException {
        ps.setObject(1, id);
        ps.setObject(2, UUID.fromString(TENANT_A));
        ps.setObject(3, UUID.fromString(COMMUNITY_A));
        ps.setString(4, title);
        ps.setString(5, content);
        ps.setString(6, category);
        ps.setString(7, status);
        if (publishedAt == null) {
            ps.setTimestamp(8, null);
        } else {
            ps.setTimestamp(8, Timestamp.from(publishedAt));
        }
        ps.setObject(9, publishedAt == null ? null : UUID.randomUUID());
        ps.setObject(10, UUID.randomUUID());
        ps.setTimestamp(11, Timestamp.from(Instant.parse("2026-04-01T00:00:00Z")));
        ps.setTimestamp(12, Timestamp.from(Instant.parse("2026-05-01T00:00:00Z")));
        ps.executeUpdate();
    }

    @Test
    void legacyDataIsBackfilledDeterministically() throws SQLException {
        String url = POSTGRES.getJdbcUrl();
        String user = POSTGRES.getUsername();
        String pass = POSTGRES.getPassword();
        Flyway.configure().dataSource(url, user, pass).target("48").load().migrate();
        seedLegacyData(url, user, pass);
        Flyway.configure().dataSource(url, user, pass).load().migrate();

        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            // 1. 修订版状态映射与 version_no / 摘要 / aliases。
            assertEquals("PUBLISHED", singleString(st,
                    "SELECT status FROM knowledge_article_version WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"));
            assertEquals(1, singleInt(st,
                    "SELECT version_no FROM knowledge_article_version WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"));
            assertEquals("DRAFT", singleString(st,
                    "SELECT status FROM knowledge_article_version WHERE article_id = '" + DRAFT_ARTICLE + "'"));
            assertEquals("SUPERSEDED", singleString(st,
                    "SELECT status FROM knowledge_article_version WHERE article_id = '" + DISABLED_ARTICLE + "'"));
            assertEquals(120, singleInt(st,
                    "SELECT char_length(summary) FROM knowledge_article_version WHERE article_id = '"
                            + PUBLISHED_PLAIN_ARTICLE + "'"),
                    "已发布页初始摘要截取正文前 120 字符");
            assertNull(singleString(st,
                    "SELECT summary FROM knowledge_article_version WHERE article_id = '" + DRAFT_ARTICLE + "'"),
                    "未发布页不生成初始摘要");
            assertEquals(0, singleInt(st,
                    "SELECT cardinality(aliases) FROM knowledge_article_version WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"));

            // 2. 已发布页 published_version_id 指向回填修订版；未发布页为 NULL。
            assertEquals(singleString(st,
                            "SELECT id::text FROM knowledge_article_version WHERE article_id = '"
                                    + PUBLISHED_HEADING_ARTICLE + "'"),
                    singleString(st,
                            "SELECT published_version_id::text FROM knowledge_article WHERE id = '"
                                    + PUBLISHED_HEADING_ARTICLE + "'"));
            assertNull(singleString(st,
                    "SELECT published_version_id FROM knowledge_article WHERE id = '" + DRAFT_ARTICLE + "'"));

            // 3. 标题模式章节切分与 heading_path / H2 headings_json。
            assertEquals(4, singleInt(st,
                    "SELECT count(*) FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE + "'"));
            assertEquals("小区装修管理", singleString(st,
                    "SELECT heading FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE
                            + "' AND s.ordinal = 1"));
            assertEquals("装修申请", singleString(st,
                    "SELECT heading_path[2] FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE
                            + "' AND s.ordinal = 3"));
            assertEquals("[\"装修申请\", \"施工时间\"]", singleString(st,
                    "SELECT headings_json::text FROM knowledge_article_version WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"));
            assertEquals("sec-2", singleString(st,
                    "SELECT anchor FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE
                            + "' AND s.ordinal = 2"));

            // 3.1 SQL 回填切分与 Java SectionSplitterService 完全一致（anchor/内容/字数/哈希）。
            var javaSections = new com.propertyagent.server.knowledge.application.SectionSplitterService()
                    .split(HEADING_CONTENT).sections();
            assertEquals(javaSections.size(), singleInt(st,
                    "SELECT count(*) FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE + "'"));
            for (var draft : javaSections) {
                assertEquals(draft.content(), singleString(st,
                        "SELECT s.content FROM knowledge_section s JOIN knowledge_article_version v"
                                + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE
                                + "' AND s.anchor = '" + draft.anchor() + "'"),
                        "SQL 与 Java 切分内容必须一致: " + draft.anchor());
                assertEquals(draft.charCount(), singleInt(st,
                        "SELECT s.char_count FROM knowledge_section s JOIN knowledge_article_version v"
                                + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE
                                + "' AND s.anchor = '" + draft.anchor() + "'"));
                assertEquals(draft.contentHash(), singleString(st,
                        "SELECT s.content_hash FROM knowledge_section s JOIN knowledge_article_version v"
                                + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_HEADING_ARTICLE
                                + "' AND s.anchor = '" + draft.anchor() + "'"));
            }

            // 3.2 超长标题截断为 300 字符，迁移不中断。
            assertEquals(300, singleInt(st,
                    "SELECT char_length(heading) FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + LONG_HEADING_ARTICLE + "'"));

            // 4. 无标题长文本按空行聚合为 <= 800 字符子块。
            assertEquals(2, singleInt(st,
                    "SELECT count(*) FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_PLAIN_ARTICLE + "'"));
            assertEquals(0, singleInt(st,
                    "SELECT count(*) FROM knowledge_section s JOIN knowledge_article_version v"
                            + " ON v.id = s.version_id WHERE v.article_id = '" + PUBLISHED_PLAIN_ARTICLE
                            + "' AND s.char_count > 800"),
                    "无标题回填章节不得超过 800 字符");

            // 5. 默认受众：已发布 → OWNER，草稿/停用 → STAFF 且 allowed_roles = NULL。
            assertEquals("OWNER", singleString(st,
                    "SELECT audience FROM knowledge_article_audience WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"));
            assertEquals("STAFF", singleString(st,
                    "SELECT audience FROM knowledge_article_audience WHERE article_id = '" + DRAFT_ARTICLE + "'"));
            assertEquals("STAFF", singleString(st,
                    "SELECT audience FROM knowledge_article_audience WHERE article_id = '" + DISABLED_ARTICLE + "'"));
            assertEquals(0, singleInt(st,
                    "SELECT count(*) FROM knowledge_article_audience WHERE allowed_roles IS NOT NULL"));

            // 6. 存量来源回填至 knowledge_source_document + knowledge_article_source_link。
            assertEquals(1, singleInt(st, "SELECT count(*) FROM knowledge_source_document"));
            assertEquals(1, singleInt(st, "SELECT count(*) FROM knowledge_article_source_link"));
            assertEquals(PUBLISHED_HEADING_ARTICLE.toString(), singleString(st,
                    "SELECT article_id::text FROM knowledge_article_source_link"));
            assertNull(singleString(st,
                    "SELECT extracted_text FROM knowledge_source_document"),
                    "存量来源未保存正文，回填后 extracted_text 为 NULL");

            // 7. slug 确定性生成且非空。
            assertEquals(0, singleInt(st, "SELECT count(*) FROM knowledge_article WHERE slug IS NULL"));
            assertTrue(singleString(st,
                    "SELECT slug FROM knowledge_article WHERE id = '" + PUBLISHED_HEADING_ARTICLE + "'")
                    .startsWith("page-"));

            // 8. 外发开关按既有小区建行，默认双关闭。
            assertEquals(0, singleInt(st,
                    "SELECT count(*) FROM knowledge_outbound_setting WHERE curation_outbound_enabled"
                            + " OR internal_wiki_outbound_enabled"));
            assertEquals(2, singleInt(st, "SELECT count(*) FROM knowledge_outbound_setting"),
                    "每个既有小区一行外发开关");
        }
    }

    @Test
    void constraintsEnforceInvariantsI1I2I3I4AndI7() throws SQLException {
        String url = POSTGRES.getJdbcUrl();
        String user = POSTGRES.getUsername();
        String pass = POSTGRES.getPassword();
        Flyway.configure().dataSource(url, user, pass).target("48").load().migrate();
        seedLegacyData(url, user, pass);
        Flyway.configure().dataSource(url, user, pass).load().migrate();

        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            // I1：每页至多 1 个 PUBLISHED 修订版。
            assertThrows(SQLException.class, () -> st.executeUpdate("""
                    INSERT INTO knowledge_article_version
                        (id, tenant_id, community_id, article_id, version_no, title, content_md,
                         content_hash, status, source_kind)
                    VALUES (gen_random_uuid(), '%s', '%s', '%s', 2, '重复发布', 'x', repeat('a', 64),
                            'PUBLISHED', 'MANUAL')
                    """.formatted(TENANT_A, COMMUNITY_A, PUBLISHED_HEADING_ARTICLE)),
                    "I1：同页第二个 PUBLISHED 修订版必须被拒绝");

            // I2：每页至多 1 个活跃工作修订版（DRAFT / IN_REVIEW）。
            assertThrows(SQLException.class, () -> st.executeUpdate("""
                    INSERT INTO knowledge_article_version
                        (id, tenant_id, community_id, article_id, version_no, title, content_md,
                         content_hash, status, source_kind)
                    VALUES (gen_random_uuid(), '%s', '%s', '%s', 2, '第二草稿', 'x', repeat('b', 64),
                            'DRAFT', 'MANUAL')
                    """.formatted(TENANT_A, COMMUNITY_A, DRAFT_ARTICLE)),
                    "I2：同页第二个活跃草稿必须被拒绝");

            // I4：修订版不得跨域引用知识页。
            assertThrows(SQLException.class, () -> st.executeUpdate("""
                    INSERT INTO knowledge_article_version
                        (id, tenant_id, community_id, article_id, version_no, title, content_md,
                         content_hash, status, source_kind)
                    VALUES (gen_random_uuid(), '%s', '%s', '%s', 9, '跨域', 'x', repeat('c', 64),
                            'DRAFT', 'MANUAL')
                    """.formatted(TENANT_B, COMMUNITY_B, PUBLISHED_HEADING_ARTICLE)),
                    "I4：跨域修订版必须被复合外键拒绝");

            // I3：已发布页不得清空 published_version_id / 未发布页不得持有该列。
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE knowledge_article SET published_version_id = NULL WHERE id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"),
                    "I3：PUBLISHED 页面必须持有 published_version_id");
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE knowledge_article SET status = 'PUBLISHED' WHERE id = '" + DRAFT_ARTICLE + "'"),
                    "I3：未持有修订版不得置为 PUBLISHED");

            // I7：PUBLISHED / SUPERSEDED 内容列不可修改。
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE knowledge_article_version SET content_md = '被篡改' WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "' AND status = 'PUBLISHED'"),
                    "I7：已发布修订版正文不可修改");
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE knowledge_article_version SET title = '被篡改' WHERE article_id = '"
                            + DISABLED_ARTICLE + "' AND status = 'SUPERSEDED'"),
                    "I7：已替代修订版标题不可修改");
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE knowledge_article_version SET status = 'DRAFT' WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "' AND status = 'PUBLISHED'"),
                    "I7：PUBLISHED 仅允许跃迁到 SUPERSEDED");
            st.executeUpdate("UPDATE knowledge_article_version SET status = 'SUPERSEDED' WHERE article_id = '"
                    + PUBLISHED_HEADING_ARTICLE + "' AND status = 'PUBLISHED'");
            assertEquals("SUPERSEDED", singleString(st,
                    "SELECT status FROM knowledge_article_version WHERE article_id = '"
                            + PUBLISHED_HEADING_ARTICLE + "'"));

            // 受众约束：非 STAFF 受众不得配置 allowed_roles。
            assertThrows(SQLException.class, () -> st.executeUpdate("""
                    INSERT INTO knowledge_article_audience
                        (tenant_id, community_id, article_id, audience, allowed_roles)
                    VALUES ('%s', '%s', '%s', 'REPAIR', ARRAY['ROLE-002'])
                    """.formatted(TENANT_A, COMMUNITY_A, PUBLISHED_HEADING_ARTICLE)),
                    "REPAIR 受众不得配置 allowed_roles");
        }
    }

    @Test
    void allNewTablesForceRlsAndHideCrossDomainRowsFromApplicationRole() throws SQLException {
        String url = POSTGRES.getJdbcUrl();
        String user = POSTGRES.getUsername();
        String pass = POSTGRES.getPassword();
        Flyway.configure().dataSource(url, user, pass).target("48").load().migrate();
        seedLegacyData(url, user, pass);
        Flyway.configure().dataSource(url, user, pass).load().migrate();

        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            for (String table : NEW_TABLES) {
                try (ResultSet rs = st.executeQuery(
                        "SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = '" + table + "'")) {
                    assertTrue(rs.next(), "表 " + table + " 必须存在");
                    assertTrue(rs.getBoolean(1), table + " 必须 ENABLE ROW LEVEL SECURITY");
                    assertTrue(rs.getBoolean(2), table + " 必须 FORCE ROW LEVEL SECURITY");
                }
            }
            assertTrue(hasTrigger(st, "trg_kb_version_immutable"), "I7 触发器必须存在");
            assertTrue(indexIsUniqueAndPartial(st, "uq_kb_version_single_published"), "I1 部分唯一索引必须存在");
            assertTrue(indexIsUniqueAndPartial(st, "uq_kb_version_single_working"), "I2 部分唯一索引必须存在");
        }

        try (Connection conn = DriverManager.getConnection(url, "application_role", "app_placeholder_2026")) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                for (String table : NEW_TABLES) {
                    assertEquals(0, singleInt(st, "SELECT count(*) FROM " + table),
                            "未设置上下文时 " + table + " 必须 0 行");
                }
                st.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
                st.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
                assertEquals(5, singleInt(st, "SELECT count(*) FROM knowledge_article_version"),
                        "本域修订版可见（含超长标题回填）");
                assertEquals(5, singleInt(st, "SELECT count(*) FROM knowledge_article_audience"));
                assertTrue(singleInt(st, "SELECT count(*) FROM knowledge_section") > 0);

                st.execute("SELECT set_config('app.tenant_id', '" + TENANT_B + "', true)");
                st.execute("SELECT set_config('app.community_id', '" + COMMUNITY_B + "', true)");
                assertEquals(0, singleInt(st, "SELECT count(*) FROM knowledge_article_version"),
                        "跨域修订版必须不可见");
                assertThrows(SQLException.class, () -> st.executeUpdate("""
                        INSERT INTO knowledge_article_version
                            (id, tenant_id, community_id, article_id, version_no, title, content_md,
                             content_hash, status, source_kind)
                        VALUES (gen_random_uuid(), '%s', '%s', '%s', 5, '越权', 'x', repeat('d', 64),
                                'DRAFT', 'MANUAL')
                        """.formatted(TENANT_A, COMMUNITY_A, DISABLED_ARTICLE)),
                        "跨域 INSERT 必须被 RLS 拒绝");
                conn.rollback();

                // I7 补强：应用角色不可物理删除已发布修订版（删除后重放可绕过不可变性）。
                st.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
                st.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
                assertThrows(SQLException.class,
                        () -> st.executeUpdate("DELETE FROM knowledge_article_version"
                                + " WHERE article_id = '" + PUBLISHED_PLAIN_ARTICLE + "'"
                                + " AND status = 'PUBLISHED'"),
                        "application_role 不得删除 PUBLISHED 修订版");
                conn.rollback();

                // 事务被触发器中止后，重新开事务确认数据完好。
                st.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
                st.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
                assertEquals(1, singleInt(st, "SELECT count(*) FROM knowledge_article_version"
                        + " WHERE article_id = '" + PUBLISHED_PLAIN_ARTICLE + "' AND status = 'PUBLISHED'"));
                conn.rollback();
            }
        }
    }

    // ---------- helpers ----------

    private static boolean hasTrigger(Statement st, String trigger) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT count(*) FROM pg_trigger WHERE tgname = '" + trigger + "' AND NOT tgisinternal")) {
            return rs.next() && rs.getInt(1) == 1;
        }
    }

    private static boolean indexIsUniqueAndPartial(Statement st, String index) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT i.indisunique, i.indpred FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid "
                        + "WHERE c.relname = '" + index + "'")) {
            return rs.next() && rs.getBoolean(1) && rs.getObject(2) != null;
        }
    }

    private static long singleInt(Statement st, String sql) throws SQLException {
        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next(), "查询必须返回一行: " + sql);
            return rs.getLong(1);
        }
    }

    private static String singleString(Statement st, String sql) throws SQLException {
        try (ResultSet rs = st.executeQuery(sql)) {
            assertTrue(rs.next(), "查询必须返回一行: " + sql);
            return rs.getString(1);
        }
    }
}
