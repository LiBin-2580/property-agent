package com.propertyagent.server.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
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
import static org.junit.jupiter.api.Assertions.assertNull;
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

    /** TEST-MIG-002 独立容器：增量升级（V3 基线 → 最新）需要从未升级的干净库开始。 */
    @Container
    static final PostgreSQLContainer POSTGRES_INCR = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    /** TEST-MIG-005 独立容器：V8 唯一索引 expand/contract 演练，不污染共享容器。 */
    @Container
    static final PostgreSQLContainer POSTGRES_EXPAND_CONTRACT = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    /** TEST-MIG-005 独立容器：V11 bill 表 expand/contract 演练，不污染共享容器。 */
    @Container
    static final PostgreSQLContainer POSTGRES_V11_EXPAND_CONTRACT = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    /** TEST-MIG-002 独立容器：V11 基线增量升级到 V13_1，不污染共享容器。 */
    @Container
    static final PostgreSQLContainer POSTGRES_V11_INCREMENTAL = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    /** V24_2 增量升级独立容器：V24_1 基线 → V24_2，验证数据回填与约束。 */
    @Container
    static final PostgreSQLContainer POSTGRES_V24_2_INCREMENTAL = new PostgreSQLContainer("postgres:18.4")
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

        assertEquals(58, result.migrationsExecuted, "全部迁移均执行，含 Wiki、维修图片就绪与技能档案");
        assertEquals("54", result.targetSchemaVersion, "含维修员技能档案");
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
            // V9：知识库条目与发布/停用事件表（ENTITY-KB-001，STATE-KB-001 审计）
            assertTableExists(st, "knowledge_article");
            assertTableExists(st, "knowledge_article_event");
            // V30：知识文档导入两张表（ENTITY-KB-002/003，System Design §11.3）
            assertTableExists(st, "knowledge_import_credential");
            assertTableExists(st, "knowledge_article_source");
            // V10：对话/消息/意图/控制事件四表（ENTITY-CS-001/002/003，STATE-CS-001）
            assertTableExists(st, "conversation");
            assertTableExists(st, "message");
            assertTableExists(st, "intent");
            assertTableExists(st, "conversation_control_event");
            // V31：客服会话工单来源事实与首次请求指纹。
            assertTableExists(st, "conversation_work_order_source");
            // V11：账单最小表（ENTITY-BILL-002，FR-CS-010、AC-031、TEST-SEC-010）
            assertTableExists(st, "bill");
            // V12：Agent Run 登记载体（P006-M4-1a，System Design §10.1）
            assertTableExists(st, "agent_run");
            // V13：AgentControl/WorkItem/FailedTask（P006-M4-3，ENTITY-AGT-002/ENTITY-OPS-001）
            assertTableExists(st, "agent_control");
            assertTableExists(st, "work_item");
            assertTableExists(st, "failed_task");
            // V16/V17：M6 收费标准、预览、缴费、分配与更正。
            assertTableExists(st, "charge_standard");
            assertTableExists(st, "bill_preview");
            assertTableExists(st, "payment");
            assertTableExists(st, "payment_allocation");
            assertTableExists(st, "payment_adjustment");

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
            assertRlsForced(st, "knowledge_article");
            assertRlsForced(st, "knowledge_article_event");
            assertRlsForced(st, "knowledge_import_credential");
            assertRlsForced(st, "knowledge_article_source");
            // V10：对话四表强制 RLS（System Design §7.1/§7.2，TEST-MIG-004 扩展）
            assertRlsForced(st, "conversation");
            assertRlsForced(st, "message");
            assertRlsForced(st, "intent");
            assertRlsForced(st, "conversation_control_event");
            // V11：账单表强制 RLS（System Design §7.1/§7.2，TEST-MIG-004 扩展）
            assertRlsForced(st, "bill");
            assertRlsForced(st, "charge_standard");
            assertRlsForced(st, "bill_preview");
            assertRlsForced(st, "payment");
            assertRlsForced(st, "payment_allocation");
            assertRlsForced(st, "payment_adjustment");
            assertPartialUniqueIndex(st, "uk_bill_active_period");
            // V21：collection 四表强制 RLS（P008 M7-1）
            assertTableExists(st, "collection_task");
            assertTableExists(st, "collection_reminder");
            assertTableExists(st, "payment_promise");
            assertTableExists(st, "service_dispute");
            assertRlsForced(st, "collection_task");
            assertRlsForced(st, "collection_reminder");
            assertRlsForced(st, "payment_promise");
            assertRlsForced(st, "service_dispute");
            assertUniqueIndex(st, "uk_bill_tenant_no");
            // V21：composite FK 目标唯一索引
            assertUniqueIndex(st, "uk_bill_tenant_community_id");
            assertUniqueIndex(st, "uk_owner_account_tenant_community_id");
            assertUniqueIndex(st, "uk_collection_task_tenant_community_id");
            // V21：条件唯一索引
            assertPartialUniqueIndex(st, "uq_collection_task_active");
            assertPartialUniqueIndex(st, "uq_payment_promise_active");
            assertPartialUniqueIndex(st, "uq_service_dispute_open");
            // V21：composite FK 约束
            assertConstraintExists(st, "fk_collection_task_bill_tenant_community");
            assertConstraintExists(st, "fk_collection_task_unit_tenant_community");
            assertConstraintExists(st, "fk_collection_task_owner_tenant_community");
            assertConstraintExists(st, "fk_collection_reminder_task_tenant_community");
            // V21：stage CHECK 约束
            assertConstraintExists(st, "ck_collection_task_stage");
            assertConstraintExists(st, "ck_collection_reminder_stage");
            // V33：批量催缴批次/项强制 RLS 与复合约束
            assertTableExists(st, "collection_reminder_batch");
            assertTableExists(st, "collection_reminder_batch_item");
            assertRlsForced(st, "collection_reminder_batch");
            assertRlsForced(st, "collection_reminder_batch_item");
            assertUniqueIndex(st, "uk_collection_reminder_batch_item");
            assertConstraintExists(st, "fk_collection_reminder_batch_item_task");
            // V22：种子 workflow_task 存在（为每个 tenant/community 插入一条）
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM workflow_task WHERE type = 'collection_daily_scan'")) {
                assertTrue(rs.next());
                assertTrue(rs.getInt(1) >= 1, "V22 种子 collection_daily_scan 任务必须存在");
            }
            // V23：audit_event 强制 RLS + append-only trigger
            assertTableExists(st, "audit_event");
            assertRlsForced(st, "audit_event");
            // V23：audit_event 不可变 trigger 存在
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM information_schema.triggers "
                            + "WHERE event_object_table = 'audit_event' "
                            + "AND trigger_name IN ('trg_audit_event_no_update','trg_audit_event_no_delete')")) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1), "audit_event 必须有 UPDATE 和 DELETE 两个不可变 trigger");
            }
            // V29：审计异常 Case 表、双域候选键与 FORCE RLS（P016-B02-C05）
            assertTableExists(st, "audit_exception_case");
            assertRlsForced(st, "audit_exception_case");
            assertUniqueIndex(st, "uk_audit_event_tenant_community_id");
            assertUniqueIndex(st, "uk_internal_account_tenant_community_id");
            assertUniqueIndex(st, "uk_audit_exception_case_source");
            assertConstraintExists(st, "fk_audit_exception_case_source");
            assertConstraintExists(st, "fk_audit_exception_case_assignee");
            assertConstraintExists(st, "ck_audit_exception_case_status");
            // V12_1：agent_run 移除 RLS（基础设施表，Dispatcher 跨租户领取，参照 workflow_task 先例）
            try (ResultSet rs = st.executeQuery(
                    "SELECT relrowsecurity, relforcerowsecurity FROM pg_class "
                            + "WHERE relname = 'agent_run'")) {
                assertTrue(rs.next(), "agent_run 必须存在");
                assertFalse(rs.getBoolean(1), "agent_run 必须不启用 RLS（V12_1 移除）");
                assertFalse(rs.getBoolean(2), "agent_run 必须不 FORCE RLS（V12_1 移除）");
            }

            // V13：三表强制 RLS（P006-M4-3，业务表）
            assertRlsForced(st, "agent_control");
            assertRlsForced(st, "work_item");
            assertRlsForced(st, "failed_task");

            // V18：workorder 五表强制 RLS
            assertRlsForced(st, "work_order");
            assertRlsForced(st, "work_order_assignment");
            assertRlsForced(st, "work_order_event");
            assertRlsForced(st, "work_order_attachment");
            assertRlsForced(st, "work_order_timeout_settings");

            // V24_2：failed_task 来源唯一约束（替换 V13 uq_failed_task_task）
            assertUniqueConstraint(st, "uq_failed_task_source");

            // V18：workorder 五表
            assertTableExists(st, "work_order");
            assertTableExists(st, "work_order_assignment");
            assertTableExists(st, "work_order_event");
            assertTableExists(st, "work_order_attachment");
            assertTableExists(st, "work_order_timeout_settings");
            // V18：work_order 唯一约束与索引
            assertUniqueIndex(st, "uk_work_order_no");
            assertIndexExists(st, "idx_wo_tenant_status");
            assertIndexExists(st, "idx_wo_tenant_unit");
            assertIndexExists(st, "idx_wo_tenant_updated");
            // V18：work_order_assignment 索引
            assertIndexExists(st, "idx_woa_tenant_wo");
            // V18：work_order_event 索引
            assertIndexExists(st, "idx_woe_tenant_wo");
            // V18：work_order_attachment 索引
            assertIndexExists(st, "idx_woatt_tenant_wo");
            // V18：work_order_timeout_settings 部分唯一（每 Tenant 一条默认值行）
            assertPartialUniqueIndex(st, "uk_wots_default");
            assertConstraintExists(st, "fk_work_order_unit_tenant_community");
            assertConstraintExists(st, "fk_work_order_assigned_tenant_community");
            assertConstraintExists(st, "fk_work_order_recommended_tenant_community");
            assertConstraintExists(st, "fk_woa_work_order_tenant_community");
            assertConstraintExists(st, "fk_woa_repairer_tenant_community");
            assertConstraintExists(st, "ck_woa_assigned_by_type");
            assertPartialUniqueIndex(st, "uk_wots_override");
            assertConstraintExists(st, "fk_woe_work_order_tenant_community");
            assertConstraintExists(st, "fk_woatt_work_order_tenant_community");
            assertConstraintExists(st, "fk_wots_work_order_tenant_community");
            // V18：work_order_no_seq 序列存在
            try (ResultSet rs = st.executeQuery(
                    "SELECT sequencename FROM pg_sequences WHERE sequencename = 'work_order_no_seq'")) {
                assertTrue(rs.next(), "work_order_no_seq 序列必须存在");
            }

            // V24：agent_control 全量唯一约束 uq_agent_control_scope（替换 V13 部分唯一索引）
            assertUniqueConstraint(st, "uq_agent_control_scope");

            // V24_2：failed_task 生命周期扩展
            assertColumnExists(st, "failed_task", "source_id");
            assertColumnExists(st, "failed_task", "source_type");
            assertColumnExists(st, "failed_task", "business_domain");
            assertColumnExists(st, "failed_task", "takeover_by");
            assertColumnExists(st, "failed_task", "takeover_at");
            assertColumnExists(st, "failed_task", "takeover_work_item_id");
            assertColumnExists(st, "failed_task", "retry_task_id");
            assertColumnExists(st, "failed_task", "version");
            // V24_2：旧列 task_id 已重命名为 source_id
            assertColumnNotExists(st, "failed_task", "task_id");
            // V24_2：CHECK 约束
            assertConstraintExists(st, "chk_failed_task_source_type");
            assertConstraintExists(st, "chk_failed_task_status");
            assertConstraintExists(st, "chk_failed_task_business_domain");
            assertConstraintExists(st, "chk_failed_task_attempts_non_negative");
            assertConstraintExists(st, "chk_failed_task_max_attempts_positive");
            assertConstraintExists(st, "chk_failed_task_attempts_within_max");
            assertConstraintExists(st, "chk_failed_task_version_non_negative");
            assertConstraintExists(st, "chk_failed_task_status_consistency");
            // V24_2：takeover_work_item_id 非空时唯一
            assertPartialUniqueIndex(st, "uq_failed_task_takeover_work_item");
            // V24_2：不可删除 trigger
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM information_schema.triggers "
                            + "WHERE event_object_table = 'failed_task' "
                            + "AND trigger_name = 'trg_failed_task_no_delete'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "failed_task 必须有不可删除 trigger");
            }

            // V24_3：work_item business_domain 字段
            assertColumnExists(st, "work_item", "business_domain");
            assertConstraintExists(st, "chk_work_item_business_domain");
            assertIndexExists(st, "idx_work_item_domain_status");

            // V24_4：conversation 未读标记
            assertColumnExists(st, "conversation", "has_unread_for_owner");
            assertIndexExists(st, "idx_conversation_owner_unread");

            // V10：消息不可变触发器（FR-CS-009，System Design §8.3）
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM pg_trigger WHERE tgname = 'message_immutable'"
                            + " AND NOT tgisinternal")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "message_immutable 触发器必须存在");
            }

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
            assertUniqueIndex(st, "uq_owner_account_contact_tenant");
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

            // TEST-MIG-003（V12）：agent_run 唯一约束
            assertUniqueIndex(st, "uq_agent_run_id");
            assertUniqueIndex(st, "uq_agent_run_registration");

            // V12：conversation.processing_state 列存在且默认 'RESULT'
            try (ResultSet rs = st.executeQuery(
                    "SELECT column_default FROM information_schema.columns"
                            + " WHERE table_name = 'conversation' AND column_name = 'processing_state'")) {
                assertTrue(rs.next(), "conversation.processing_state 列必须存在");
                assertEquals("'RESULT'::character varying", rs.getString(1),
                        "conversation.processing_state 默认值必须为 'RESULT'");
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
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_article")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 knowledge_article 必须 0 行（TEST-MIG-004）");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM knowledge_article_event")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 knowledge_article_event 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM conversation")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 conversation 必须 0 行（TEST-MIG-004）");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM message")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 message 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM bill")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 bill 必须 0 行（TEST-MIG-004）");
            }
            // V18：workorder 五表在未设置上下文时必须 0 行
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM work_order")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 work_order 必须 0 行（TEST-MIG-004 扩展）");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM work_order_assignment")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 work_order_assignment 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM work_order_event")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 work_order_event 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM work_order_attachment")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 work_order_attachment 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM work_order_timeout_settings")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 work_order_timeout_settings 必须 0 行");
            }
            // V21：collection 四表在未设置上下文时必须 0 行
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM collection_task")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 collection_task 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM collection_reminder")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 collection_reminder 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM payment_promise")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 payment_promise 必须 0 行");
            }
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM service_dispute")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1), "未设置上下文时 service_dispute 必须 0 行");
            }
            // agent_run 无 RLS（V12_1 移除），不在此断言（参照 workflow_task）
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
    void workOrderCompositeForeignKeysRejectCrossTenantReferences() throws SQLException {
        migrate();
        try (Connection conn = superUserConnection(); Statement st = conn.createStatement()) {
            st.execute("INSERT INTO tenant(id,name) VALUES ('dddddddd-dddd-dddd-dddd-dddddddddddd','Tenant B') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO community(id,tenant_id,name) VALUES ('eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee','dddddddd-dddd-dddd-dddd-dddddddddddd','Community B') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES ('ffffffff-ffff-ffff-ffff-ffffffffffff','dddddddd-dddd-dddd-dddd-dddddddddddd','eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee','B','B') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES ('11111111-2222-3333-4444-555555555555','dddddddd-dddd-dddd-dddd-dddddddddddd','eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee','ffffffff-ffff-ffff-ffff-ffffffffffff','B-101',80,0) ON CONFLICT DO NOTHING");
            assertThrows(SQLException.class, () -> st.execute("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone) VALUES ('12345678-1234-1234-1234-123456789001','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','11111111-2222-3333-4444-555555555555','WO-cross-0001','cross tenant','13800000001')"), "work_order 不得引用其他租户的 unit");
            assertThrows(SQLException.class, () -> st.execute("INSERT INTO work_order_event(id,tenant_id,community_id,work_order_id,action,actor_type,actor_name) VALUES ('12345678-1234-1234-1234-123456789002','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','12345678-1234-1234-1234-123456789001','CREATED','INVALID','x')"), "actor_type CHECK 必须生效");
        }
    }

    @Test
    void agentAssignmentAndTimeoutOverrideConstraintsAreTenantSafe() throws SQLException {
        migrate();
        try (Connection conn = superUserConnection(); Statement st = conn.createStatement()) {
            st.execute("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES ('12345678-1234-1234-1234-123456789101','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','M5','M5') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES ('12345678-1234-1234-1234-123456789102','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','12345678-1234-1234-1234-123456789101','M5-101',80,0) ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone) VALUES ('12345678-1234-1234-1234-123456789103','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','12345678-1234-1234-1234-123456789102','WO-20260827-000101','agent test','13800000001') ON CONFLICT DO NOTHING");
            st.execute("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,assigned_by,reason) VALUES ('12345678-1234-1234-1234-123456789104','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','12345678-1234-1234-1234-123456789103',(SELECT id FROM internal_account WHERE username='seed-admin'),'AGENT','12345678-1234-1234-1234-123456789199','Agent recommendation')");
            st.execute("INSERT INTO work_order_timeout_settings(id,tenant_id,community_id,work_order_id,updated_by) VALUES ('12345678-1234-1234-1234-123456789105','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','12345678-1234-1234-1234-123456789103',(SELECT id FROM internal_account WHERE username='seed-admin'))");
            assertThrows(SQLException.class, () -> st.execute("INSERT INTO work_order_timeout_settings(id,tenant_id,community_id,work_order_id,updated_by) VALUES ('12345678-1234-1234-1234-123456789106','" + SEED_TENANT_ID + "','" + SEED_COMMUNITY_ID + "','12345678-1234-1234-1234-123456789103',(SELECT id FROM internal_account WHERE username='seed-admin'))"), "同工单覆盖只能有一条");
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

    private static void upgradePopulatedFinanceTurnsFromV43(String url, String user, String pass) throws SQLException {
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            st.executeUpdate("""
                    INSERT INTO assistant_finance_chat_turn
                        (turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,status,bill_month,as_of_date)
                    SELECT gen_random_uuid(),tenant_id,community_id,id,gen_random_uuid(),repeat('a',64),
                           'ASK','SUCCEEDED',DATE '2026-03-01',DATE '2026-04-20'
                    FROM internal_account WHERE username='test-user'
                    """);
            st.executeUpdate("""
                    INSERT INTO assistant_finance_chat_turn
                        (turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,engine,status,loop_role,
                         loop_model_id,loop_model_revision,loop_catalog_digest,loop_as_of_date,loop_retry_cipher)
                    SELECT gen_random_uuid(),tenant_id,community_id,id,gen_random_uuid(),repeat('b',64),
                           'ASK','LOOP','RUNNING','ROLE-003','deepseek-flash',2,repeat('c',64),DATE '2026-04-20',
                           decode('0123','hex') FROM internal_account WHERE username='test-user'
                    """);
            st.execute("CREATE TEMP TABLE v43_turn_snapshot AS "
                    + "SELECT turn_id,to_jsonb(t) AS original FROM assistant_finance_chat_turn t");
            Flyway flyway = Flyway.configure().dataSource(url, user, pass).target("44").load();
            assertEquals("43", flyway.info().current().getVersion().toString());
            assertEquals(1, flyway.migrate().migrationsExecuted);
            assertEquals("V44__staff_finance_demo_conversation.sql", flyway.info().current().getScript());
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_finance_chat_turn t JOIN v43_turn_snapshot s USING (turn_id)
                    WHERE to_jsonb(t) - ARRAY['conversation_id','display_question','display_content','clarify_options',
                            'model_projection','history_source_id','fixed_selection','is_clarification_reply'] = s.original
                      AND conversation_id IS NULL AND display_question IS NULL AND display_content IS NULL
                      AND clarify_options IS NULL AND model_projection IS NULL AND history_source_id IS NULL
                      AND NOT fixed_selection AND NOT is_clarification_reply
                    """)) {
                assertTrue(rows.next());
                assertEquals(2, rows.getInt(1), "REGEX 与 LOOP 的全部旧字段保留，演示会话字段仅使用迁移默认值");
            }
            assertRlsForced(st, "assistant_finance_chat_turn");
            assertRlsForced(st, "assistant_chat_step");

            st.executeUpdate("""
                    INSERT INTO assistant_finance_chat_turn
                        (turn_id,conversation_id,tenant_id,community_id,actor_id,request_key,
                         request_digest,mode,engine,status,loop_role,loop_model_id,loop_model_revision,
                         loop_catalog_digest,loop_as_of_date,display_question,display_content,clarify_options)
                    SELECT ids.id,ids.id,a.tenant_id,a.community_id,a.id,gen_random_uuid(),
                           repeat('d',64),'ASK','LOOP','CLARIFY','ROLE-003','deepseek-flash',2,
                           repeat('c',64),DATE '2026-04-20','测试问题','要查哪个月的未缴物业费？',ARRAY['2026-03']
                      FROM internal_account a CROSS JOIN (SELECT gen_random_uuid() AS id) ids
                     WHERE a.username='test-user'
                    """);
            st.execute("CREATE TEMP TABLE v44_turn_snapshot AS "
                    + "SELECT turn_id,to_jsonb(t) AS original FROM assistant_finance_chat_turn t");
            Flyway latest = Flyway.configure().dataSource(url, user, pass).target("45").load();
            assertEquals(1, latest.migrate().migrationsExecuted);
            assertEquals("V45__assistant_chat_history_quota_and_model_calls.sql", latest.info().current().getScript());
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_finance_chat_turn t JOIN v44_turn_snapshot s USING (turn_id)
                    WHERE to_jsonb(t) @> s.original
                    """)) {
                assertTrue(rows.next());
                assertEquals(3, rows.getInt(1), "V45 保留既有轮次原始字段");
            }
            for (String table : new String[] {"assistant_chat_conversation", "assistant_chat_message",
                    "assistant_chat_quota_lock", "assistant_chat_quota_event", "assistant_chat_model_call"})
                assertRlsForced(st, table);
            try (ResultSet rows = st.executeQuery("""
                    SELECT (SELECT count(*) FROM assistant_chat_conversation),
                           (SELECT count(*) FROM assistant_chat_message)
                    """)) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1), "仅为已有获准记录建立查询锚点");
                assertEquals(0, rows.getInt(2), "历史正文仍有唯一存储位置");
            }
            st.execute("CREATE TEMP TABLE v45_turn_snapshot AS "
                    + "SELECT turn_id,to_jsonb(t) AS original FROM assistant_finance_chat_turn t");
            var v46 = Flyway.configure().dataSource(url, user, pass).target("46").load();
            assertEquals(1, v46.migrate().migrationsExecuted);
            assertEquals("V46__assistant_chat_conversation_management_and_stream.sql",
                    v46.info().current().getScript());
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_finance_chat_turn t JOIN v45_turn_snapshot s USING(turn_id)
                    WHERE to_jsonb(t) @> s.original AND NOT loop_native_tools AND stream_revision=1
                    """)) {
                assertTrue(rows.next());
                assertEquals(3, rows.getInt(1), "旧会话保持 JSON 协议和原始数据");
            }
            assertRlsForced(st, "assistant_chat_conversation");
            assertRlsForced(st, "assistant_chat_message");
            st.execute("""
                    INSERT INTO assistant_chat_model_call(tenant_id,community_id,actor_id,turn_id,call_no,
                        model_id,prompt_version,latency_ms,invalid_output)
                    SELECT tenant_id,community_id,actor_id,turn_id,1,'deepseek-flash','staff-query-loop-reason-v2',12,false
                    FROM assistant_finance_chat_turn WHERE conversation_id IS NOT NULL
                    """);
            var wikiTarget = Flyway.configure().dataSource(url, user, pass).target("52").load();
            assertEquals(6, wikiTarget.migrate().migrationsExecuted);
            assertEquals("V52__knowledge_curation_job_gap.sql", wikiTarget.info().current().getScript());
            var finalTarget = Flyway.configure().dataSource(url, user, pass).load();
            assertEquals(2, finalTarget.migrate().migrationsExecuted);
            assertEquals("V54__repairer_skill_profile.sql", finalTarget.info().current().getScript());
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_finance_chat_turn
                     WHERE engine='LOOP' AND loop_roles IS DISTINCT FROM ARRAY[loop_role]
                    """)) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1), "旧 LOOP 轮次按主角色回填 loop_roles");
            }
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_finance_chat_turn
                     WHERE engine='REGEX' AND loop_roles IS NOT NULL
                    """)) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1), "REGEX 轮次不写 loop_roles");
            }
            // expand 阶段：旧实例仍可不写 loop_roles 完成 INSERT，读取侧回退主角色
            st.executeUpdate("""
                    INSERT INTO assistant_finance_chat_turn
                        (turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,engine,status,
                         loop_role,loop_model_id,loop_model_revision,loop_catalog_digest,loop_as_of_date)
                    SELECT gen_random_uuid(),tenant_id,community_id,id,gen_random_uuid(),repeat('e',64),
                           'ASK','LOOP','RUNNING','ROLE-003','deepseek-flash',2,repeat('c',64),
                           DATE '2026-04-20'
                      FROM internal_account WHERE username='test-user'
                    """);
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_finance_chat_turn
                     WHERE request_digest=repeat('e',64) AND loop_roles IS NULL
                    """)) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1), "旧实例 INSERT 不写 loop_roles 仍成功");
            }
            for (String invalid : new String[] {
                "ARRAY[]::text[]", "ARRAY['ROLE-004']", "ARRAY['ROLE-001']"}) {
                assertThrows(
                        SQLException.class,
                        () ->
                                st.executeUpdate(
                                        """
                                        INSERT INTO assistant_finance_chat_turn
                                            (turn_id,tenant_id,community_id,actor_id,request_key,request_digest,
                                             mode,engine,status,loop_role,loop_roles,loop_model_id,
                                             loop_model_revision,loop_catalog_digest,loop_as_of_date)
                                        SELECT gen_random_uuid(),tenant_id,community_id,id,gen_random_uuid(),
                                               repeat('f',64),'ASK','LOOP','RUNNING','ROLE-003',%s,
                                               'deepseek-flash',2,repeat('c',64),DATE '2026-04-20'
                                          FROM internal_account WHERE username='test-user'
                                        """
                                                .formatted(invalid)));
            }
            try (ResultSet rows = st.executeQuery("""
                    SELECT count(*) FROM assistant_chat_model_call WHERE purpose='QUERY'
                      AND started_offset_ms IS NULL AND estimated_cost_micros_cny IS NULL AND latency_ms=12
                    """)) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1), "旧调用保留耗时，未知用量和时差仍为空");
            }
            assertRlsForced(st, "assistant_chat_feedback");
            assertRlsForced(st, "assistant_chat_summary");
        }
    }

    @Test
    void incrementalUpgradeFromV8PreservesSeedAndReachesLatest() throws SQLException {
        // TEST-MIG-002（Quality Spec §11.2）：从 M2 发布基线 V8 增量升级到最新，
        // 不修改历史脚本（历史脚本 checksum 不匹配由 Flyway 拒绝）。
        String url = POSTGRES_INCR.getJdbcUrl();
        String user = POSTGRES_INCR.getUsername();
        String pass = POSTGRES_INCR.getPassword();

        // 1. 迁移到 V8（M2 发布基线）
        Flyway.configure().dataSource(url, user, pass)
                .target("8").load().migrate();
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            assertSeedPresent(st);
            // V8 时代无 V9+ 表
            try (ResultSet rs = st.executeQuery("SELECT to_regclass('public.knowledge_article')")) {
                assertTrue(rs.next());
                assertNull(rs.getObject(1), "V8 基线不应存在 V9+ 表");
            }
        }

        // 2. 插入 V8 时代业务数据（用种子 tenant/community）
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            // internal_account（非 seed-admin，避免与 V5 种子冲突）
            st.execute("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                    + " password_hash, status, version) VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-111111111111', '"
                    + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "', 'test-user', '测试用户', 'x', 'ACTIVE', 0)");
            // owner_contact（phone 使用 "13800000099"，避免与种子数据唯一约束冲突）
            st.execute("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                    + " VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-222222222222', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', '测试联系人', '13800000099', 0)");
            // owner_account（contact 引用、phone 唯一）
            st.execute("INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                    + " password_hash, status, version) VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-333333333333', '"
                    + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "', 'aaaaaaaa-aaaa-aaaa-aaaa-222222222222',"
                    + " '13800000099', 'x', 'ACTIVE', 0)");
            // import_batch
            st.execute("INSERT INTO import_batch (id, tenant_id, community_id, file_name, template_version,"
                    + " status, object_key, total_rows, version) VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-444444444444', '"
                    + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "', 'test.xlsx', 'v1', 'READY',"
                    + " 'tenant/a/imports/test.xlsx', 1, 0)");
        }

        // 3. 在同一增量库补入 V43 收据后升级至最新，再检查 V8 业务数据。
        Flyway.configure().dataSource(url, user, pass).target("43").load().migrate();
        upgradePopulatedFinanceTurnsFromV43(url, user, pass);
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            assertSeedPresent(st);
            // V8 时代业务数据保留
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM internal_account WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-111111111111'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V8 时代 internal_account 必须保留");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM owner_contact WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-222222222222'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V8 时代 owner_contact 必须保留");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM owner_account WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-333333333333'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V8 时代 owner_account 必须保留");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM import_batch WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-444444444444'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V8 时代 import_batch 必须保留");
            }
            // V9~V11 表存在
            assertUniqueIndex(st, "uq_owner_account_contact_tenant");
            assertTableExists(st, "knowledge_article");
            assertTableExists(st, "knowledge_article_event");
            assertTableExists(st, "conversation");
            assertTableExists(st, "message");
            assertTableExists(st, "intent");
            assertTableExists(st, "conversation_control_event");
            assertTableExists(st, "bill");
        }
    }

    @Test
    void v8UniqueIndexExpandContractRollback() throws SQLException {
        // TEST-MIG-005（Quality Spec §11.5）：V8 唯一索引 expand/contract 演练。
        // expand：存量重复数据使升级失败（快速失败暴露，人工清理后重试）；
        // contract 回滚：drop 索引后数据完好、可重建，重建后约束恢复。
        String url = POSTGRES_EXPAND_CONTRACT.getJdbcUrl();
        String user = POSTGRES_EXPAND_CONTRACT.getUsername();
        String pass = POSTGRES_EXPAND_CONTRACT.getPassword();
        Flyway flyway = Flyway.configure().dataSource(url, user, pass).load();

        // 1. 迁移到 V7（V8 前基线）
        Flyway.configure().dataSource(url, user, pass).target("7").load().migrate();

        // 2. 插入联系人 X + 两个重复 contact 账号（phone 必须不同 138/139，
        //    否则被 V6 uq_owner_account_phone_tenant 挡掉，与 V8 无关）
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            st.execute("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                    + " VALUES ('33333333-3333-3333-3333-333333333333', '" + SEED_TENANT_ID
                    + "', '" + SEED_COMMUNITY_ID + "', '演练联系人', '13800000000')");
            st.execute("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                    + " phone, password_hash, status) VALUES ('44444444-4444-4444-4444-444444444444',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " '33333333-3333-3333-3333-333333333333', '13800000000', 'x', 'ACTIVE')");
            st.execute("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                    + " phone, password_hash, status) VALUES ('55555555-5555-5555-5555-555555555555',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " '33333333-3333-3333-3333-333333333333', '13900000000', 'x', 'ACTIVE')");
        }

        // 3. 升级到 V8 → 唯一索引拒绝存量重复（快速失败）
        assertThrows(FlywayException.class, flyway::migrate,
                "V8 唯一索引必须拒绝同 (tenant_id, contact_id) 的存量重复");

        // 4. repair 清 failed 记录 + 人工清理重复（保留 phone 138）→ 升级成功
        flyway.repair();
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            st.executeUpdate("DELETE FROM owner_account WHERE phone = '13900000000'");
        }
        flyway.migrate();

        // 5. contract 回滚演练：drop 唯一索引（模拟回滚 V8）→ 重复可插入（回滚窗口期行为）
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            st.execute("DROP INDEX uq_owner_account_contact_tenant");
            st.execute("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                    + " phone, password_hash, status) VALUES ('66666666-6666-6666-6666-666666666666',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " '33333333-3333-3333-3333-333333333333', '13900000000', 'x', 'DISABLED')");
        }

        // 6. 重新升级（contract 恢复）：回滚期间产生的重复会使重建失败（快速失败）→
        //    按 V8 头部指引人工清理后重建成功 → 约束恢复，新重复被拒
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            assertThrows(SQLException.class, () -> st.execute(
                    "CREATE UNIQUE INDEX uq_owner_account_contact_tenant"
                            + " ON owner_account (tenant_id, contact_id)"),
                    "回滚期间产生的重复数据必须使重建唯一索引失败（快速失败，暴露需清理）");
            st.executeUpdate("DELETE FROM owner_account WHERE phone = '13900000000'");
            st.execute("CREATE UNIQUE INDEX uq_owner_account_contact_tenant"
                    + " ON owner_account (tenant_id, contact_id)");
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                            + " phone, password_hash, status) VALUES ('77777777-7777-7777-7777-777777777777',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " '33333333-3333-3333-3333-333333333333', '14000000000', 'x', 'ACTIVE')"),
                    "重建后的唯一索引必须拒绝重复 contact_id");
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM owner_account WHERE contact_id"
                            + " = '33333333-3333-3333-3333-333333333333'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "清理后既有数据（138 ACTIVE）完好");
            }
        }
    }

    @Test
    void v11BillTableExpandContractRollback() throws SQLException {
        // TEST-MIG-005（Quality Spec §11.5）：V11 bill 表 expand/contract 演练。
        // 验证 V11 破坏性 Schema（建表）可回滚（drop 表不伤数据）、
        // V11 脚本可完整重放（无对既有对象依赖）、Flyway 不重复执行已验证版本。
        String url = POSTGRES_V11_EXPAND_CONTRACT.getJdbcUrl();
        String user = POSTGRES_V11_EXPAND_CONTRACT.getUsername();
        String pass = POSTGRES_V11_EXPAND_CONTRACT.getPassword();

        // 1. 迁移到 V10（V11 前基线）
        Flyway.configure().dataSource(url, user, pass).target("10").load().migrate();
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            assertTableExists(st, "conversation");
            assertTableExists(st, "message");
            // 插入 V10 时代数据（先插入 owner_contact 和 owner_account 以满足外键约束）
            st.execute("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                    + " VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-555555555555', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', '演练联系人', '13800000098', 0)");
            st.execute("INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                    + " password_hash, status, version) VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', '"
                    + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "', 'aaaaaaaa-aaaa-aaaa-aaaa-555555555555',"
                    + " '13800000098', 'x', 'ACTIVE', 0)");
            st.execute("INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status, control_state, version, created_at, updated_at)"
                    + " VALUES ('bbbbbbbb-bbbb-bbbb-bbbb-111111111111', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())");
            st.execute("INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name, channel, content, created_at)"
                    + " VALUES ('bbbbbbbb-bbbb-bbbb-bbbb-222222222222', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'bbbbbbbb-bbbb-bbbb-bbbb-111111111111', 'SYSTEM', NULL, '系统', 'OTHER', 'V10 演练消息', NOW())");
        }

        // 2. 迁移到最新 → 断言 bill 表存在 + FORCE RLS + 索引 + V10 数据保留
        Flyway.configure().dataSource(url, user, pass).load().migrate();
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            assertTableExists(st, "bill");
            assertRlsForced(st, "bill");
            assertIndexExists(st, "idx_bill_unit");
            // V10 数据保留
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM conversation WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-111111111111'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V10 时代 conversation 必须保留");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM message WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-222222222222'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V10 时代 message 必须保留");
            }
        }

        // 3. contract 回滚演练：先移除 V17 对 bill 的依赖，再 DROP bill（模拟回滚 V11）。
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            // 显式按 FK 依赖顺序删除：V33 批项/批次 → payment_promise/service_dispute
            // → collection_reminder → collection_task → payment → bill
            st.execute("DROP TABLE IF EXISTS collection_reminder_batch_item");
            st.execute("DROP TABLE IF EXISTS collection_reminder_batch");
            st.execute("DROP TABLE IF EXISTS payment_promise");
            st.execute("DROP TABLE IF EXISTS service_dispute");
            st.execute("DROP TABLE IF EXISTS collection_reminder");
            st.execute("DROP TABLE IF EXISTS collection_task");
            st.execute("DROP TABLE payment_adjustment, payment_allocation, payment, bill");
            // conversation/message 数据完好
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM conversation WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-111111111111'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "drop bill 后 conversation 数据必须完好");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM message WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-222222222222'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "drop bill 后 message 数据必须完好");
            }
            // 种子 tenant/community 完好
            assertSeedPresent(st);
        }

        // 4. 重放 V11 脚本（contract 恢复）：直接执行 V11 SQL 关键语句
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            // 先插入 property_unit 以满足 bill 的外键约束
            st.execute("INSERT INTO building (id, tenant_id, community_id, name, code)"
                    + " VALUES ('dddddddd-dddd-dddd-dddd-111111111111', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', '演练楼栋', 'YLB01')");
            st.execute("INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                    + " VALUES ('dddddddd-dddd-dddd-dddd-222222222222', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'dddddddd-dddd-dddd-dddd-111111111111', 'YLB-101', 100.00, 0)");

            st.execute("CREATE TABLE bill ("
                    + "id UUID PRIMARY KEY,"
                    + "tenant_id UUID NOT NULL,"
                    + "community_id UUID NOT NULL,"
                    + "unit_id UUID NOT NULL,"
                    + "fee_type VARCHAR(32) NOT NULL,"
                    + "amount NUMERIC(12,2) NOT NULL,"
                    + "paid_amount NUMERIC(12,2) NOT NULL DEFAULT 0,"
                    + "unpaid_amount NUMERIC(12,2) NOT NULL,"
                    + "period_start DATE NOT NULL,"
                    + "period_end DATE NOT NULL,"
                    + "due_date DATE NOT NULL,"
                    + "status VARCHAR(32) NOT NULL,"
                    + "arrears_days INT,"
                    + "created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),"
                    + "updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),"
                    + "version BIGINT NOT NULL DEFAULT 0"
                    + ")");
            st.execute("CREATE INDEX idx_bill_unit ON bill (unit_id)");
            st.execute("CREATE INDEX idx_bill_status ON bill (status)");
            st.execute("CREATE INDEX idx_bill_due_date ON bill (due_date)");
            st.execute("ALTER TABLE bill ENABLE ROW LEVEL SECURITY");
            st.execute("ALTER TABLE bill FORCE ROW LEVEL SECURITY");
            st.execute("CREATE POLICY bill_rls ON bill USING (tenant_id = current_setting('app.tenant_id')::uuid)");

            // 断言 RLS 生效
            assertRlsForced(st, "bill");
            // 以超级用户插入 bill 行成功
            st.execute("INSERT INTO bill (id, tenant_id, community_id, unit_id, fee_type, amount, paid_amount, unpaid_amount, period_start, period_end, due_date, status, version)"
                    + " VALUES ('cccccccc-cccc-cccc-cccc-111111111111', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'dddddddd-dddd-dddd-dddd-222222222222', 'PROPERTY_FEE', 1000.00, 0.00, 1000.00,"
                    + " '2026-01-01', '2026-01-31', '2026-02-15', 'CONFIRMED_UNPAID', 0)");
        }

        // 5. 重复执行保护：再次 migrate → migrationsExecuted == 0
        Flyway flyway = Flyway.configure().dataSource(url, user, pass).load();
        MigrateResult result = flyway.migrate();
        assertEquals(0, result.migrationsExecuted, "已是最新，Flyway 不重复执行");
    }

    // ---------- TEST-MIG-002 扩展：V11 基线增量升级到 V13_1 ----------

    @Test
    void incrementalUpgradeFromV11PreservesSeedAndReachesV13() throws SQLException {
        // 从 V11（M3 发布基线）增量升级到 V13_1，断言：
        // 1. V3 种子（tenant/community）保留
        // 2. V11 时代业务数据（conversation/message）保留
        // 3. V12 新表 agent_run 存在且 RLS 不启用（V12_1 移除）
        // 4. V12 conversation.processing_state 列存在且默认 'RESULT'
        // 5. V13 三表（agent_control/work_item/failed_task）存在且 RLS 强制
        // 6. V13 索引存在

        String url = POSTGRES_V11_INCREMENTAL.getJdbcUrl();
        String user = POSTGRES_V11_INCREMENTAL.getUsername();
        String pass = POSTGRES_V11_INCREMENTAL.getPassword();

        // 1. 迁移到 V11（M3 发布基线）
        Flyway.configure().dataSource(url, user, pass).target("11").load().migrate();

        // 2. 插入 V11 时代数据（先插入 owner_contact/owner_account 以满足外键约束）
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            assertTableExists(st, "conversation");
            assertTableExists(st, "message");
            assertTableExists(st, "knowledge_article");
            assertTableExists(st, "bill");

            st.execute("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                    + " VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-666666666666', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'V11 演练联系人', '13800000097', 0)");
            st.execute("INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                    + " password_hash, status, version) VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-bbbbbbbbbbbb', '"
                    + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "', 'aaaaaaaa-aaaa-aaaa-aaaa-666666666666',"
                    + " '13800000097', 'x', 'ACTIVE', 0)");
            st.execute("INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status, control_state, version, created_at, updated_at)"
                    + " VALUES ('bbbbbbbb-bbbb-bbbb-bbbb-333333333333', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'aaaaaaaa-aaaa-aaaa-aaaa-bbbbbbbbbbbb', 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())");
            st.execute("INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name, channel, content, created_at)"
                    + " VALUES ('bbbbbbbb-bbbb-bbbb-bbbb-444444444444', '" + SEED_TENANT_ID + "', '"
                    + SEED_COMMUNITY_ID + "', 'bbbbbbbb-bbbb-bbbb-bbbb-333333333333', 'SYSTEM', NULL, '系统', 'OTHER', 'V11 演练消息', NOW())");
        }

        // 3. 继续升级到 V13_1（最新）
        Flyway.configure().dataSource(url, user, pass).load().migrate();

        // 4. 断言 V12 新表与列
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            // V12：agent_run 表存在
            assertTableExists(st, "agent_run");
            // V12_1：agent_run 无 RLS（基础设施表，参照 workflow_task 先例）
            try (ResultSet rs = st.executeQuery(
                    "SELECT relrowsecurity, relforcerowsecurity FROM pg_class "
                            + "WHERE relname = 'agent_run'")) {
                assertTrue(rs.next(), "agent_run 表必须存在");
                assertFalse(rs.getBoolean(1), "agent_run 必须不启用 RLS（V12_1 移除）");
                assertFalse(rs.getBoolean(2), "agent_run 必须不 FORCE RLS（V12_1 移除）");
            }
            // V12：conversation.processing_state 列存在且默认 'RESULT'
            try (ResultSet rs = st.executeQuery(
                    "SELECT column_default FROM information_schema.columns "
                            + "WHERE table_name = 'conversation' AND column_name = 'processing_state'")) {
                assertTrue(rs.next(), "conversation.processing_state 列必须存在");
                assertTrue(rs.getString(1).contains("RESULT"), "processing_state 默认值必须为 RESULT");
            }

            // V13：三表存在且 RLS 强制
            assertTableExists(st, "agent_control");
            assertTableExists(st, "work_item");
            assertTableExists(st, "failed_task");
            assertRlsForced(st, "agent_control");
            assertRlsForced(st, "work_item");
            assertRlsForced(st, "failed_task");

            // V13：索引存在
            assertIndexExists(st, "idx_agent_control_list");
            assertIndexExists(st, "idx_work_item_tenant_status");
            // V24_2：替换 idx_failed_task_tenant_status 为两个新索引
            assertIndexExists(st, "idx_failed_task_status_list");
            assertIndexExists(st, "idx_failed_task_retryable_list");

            // V11 时代数据保留
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM conversation WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-333333333333'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V11 时代 conversation 必须保留");
            }
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM message WHERE id = 'bbbbbbbb-bbbb-bbbb-bbbb-444444444444'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "V11 时代 message 必须保留");
            }

            // V3 种子保留
            assertSeedPresent(st);
        }
    }

    // ---------- V24_2：FailedTask 生命周期增量升级 ----------

    @Test
    void v242FailedTaskLifecycleIncrementalUpgrade() throws SQLException {
        // 从 V24_1（M8-2 最新）增量升级到 V24_2，断言：
        // 1. 旧数据回填（source_type=AGENT_RUN, business_domain=AGENT, version=0）
        // 2. source_id 列存在，task_id 列已重命名
        // 3. 新唯一约束 uq_failed_task_source 生效
        // 4. CHECK 约束拒绝非法值
        // 5. 不可删除 trigger 生效
        // 6. RLS USING+WITH CHECK 生效
        // 7. 新索引存在，旧索引已删除

        String url = POSTGRES_V24_2_INCREMENTAL.getJdbcUrl();
        String user = POSTGRES_V24_2_INCREMENTAL.getUsername();
        String pass = POSTGRES_V24_2_INCREMENTAL.getPassword();

        // 1. 迁移到 V24_1
        Flyway.configure().dataSource(url, user, pass)
                .target("24.1").load().migrate();

        // 2. 插入 V24_1 时代的 failed_task 数据（使用旧 schema：task_id 列）
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, task_id, task_type, status,"
                    + "  attempts, max_attempts, last_error_code, last_error_message,"
                    + "  retryable, correlation_id)"
                    + " VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-111111111111',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " 'bbbbbbbb-bbbb-bbbb-bbbb-111111111111', 'agent_run', 'FAILED',"
                    + " 3, 10, 'TIMEOUT', 'Connection timed out', true, 'corr-v242-001')");
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, task_id, task_type, status,"
                    + "  attempts, max_attempts, retryable)"
                    + " VALUES ('aaaaaaaa-aaaa-aaaa-aaaa-222222222222',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " 'bbbbbbbb-bbbb-bbbb-bbbb-222222222222', 'agent_run', 'FAILED',"
                    + " 1, 10, false)");
        }

        // 3. 升级到 V24_2
        Flyway.configure().dataSource(url, user, pass).load().migrate();

        // 4. 断言
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement st = conn.createStatement()) {

            // 4a. 旧数据回填
            try (ResultSet rs = st.executeQuery(
                    "SELECT source_type, business_domain, version"
                            + " FROM failed_task"
                            + " WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-111111111111'")) {
                assertTrue(rs.next());
                assertEquals("AGENT_RUN", rs.getString(1), "旧数据 source_type 回填为 AGENT_RUN");
                assertEquals("AGENT", rs.getString(2), "旧数据 business_domain 回填为 AGENT");
                assertEquals(0, rs.getLong(3), "旧数据 version 回填为 0");
            }

            // 4b. source_id 列存在，task_id 列已重命名
            assertColumnExists(st, "failed_task", "source_id");
            assertColumnNotExists(st, "failed_task", "task_id");

            // 4c. 新唯一约束生效：同 tenant+community+source_type+source_id 不可重复
            assertUniqueConstraint(st, "uq_failed_task_source");
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('cccccccc-cccc-cccc-cccc-111111111111',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'bbbbbbbb-bbbb-bbbb-bbbb-111111111111', 'AGENT_RUN', 'agent_run',"
                            + " 'AGENT', 'FAILED', 1, 10, false)"),
                    "uq_failed_task_source 必须拒绝同来源重复");

            // 4c. 不同 source_type 可以共存同一 source_id
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                    + "  business_domain, status, attempts, max_attempts, retryable)"
                    + " VALUES ('cccccccc-cccc-cccc-cccc-222222222222',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " 'bbbbbbbb-bbbb-bbbb-bbbb-111111111111', 'WORKFLOW_TASK', 'workflow_task',"
                    + " 'WORK_ORDER', 'FAILED', 1, 10, false)");

            // 4d. CHECK 约束拒绝非法值
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('dddddddd-dddd-dddd-dddd-111111111111',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'dddddddd-dddd-dddd-dddd-222222222222', 'INVALID', 'x',"
                            + " 'AGENT', 'FAILED', 1, 10, false)"),
                    "chk_failed_task_source_type 必须拒绝非法 source_type");

            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('dddddddd-dddd-dddd-dddd-333333333333',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'dddddddd-dddd-dddd-dddd-444444444444', 'AGENT_RUN', 'x',"
                            + " 'AGENT', 'INVALID_STATUS', 1, 10, false)"),
                    "chk_failed_task_status 必须拒绝非法 status");

            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('dddddddd-dddd-dddd-dddd-555555555555',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'dddddddd-dddd-dddd-dddd-666666666666', 'AGENT_RUN', 'x',"
                            + " 'INVALID_DOMAIN', 'FAILED', 1, 10, false)"),
                    "chk_failed_task_business_domain 必须拒绝非法 business_domain");

            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('dddddddd-dddd-dddd-dddd-777777777777',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'dddddddd-dddd-dddd-dddd-888888888888', 'AGENT_RUN', 'x',"
                            + " 'AGENT', 'FAILED', -1, 10, false)"),
                    "chk_failed_task_attempts_non_negative 必须拒绝负数 attempts");

            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('dddddddd-dddd-dddd-dddd-999999999999',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'eeeeeeee-eeee-eeee-eeee-111111111111', 'AGENT_RUN', 'x',"
                            + " 'AGENT', 'FAILED', 5, 3, false)"),
                    "chk_failed_task_attempts_within_max 必须拒绝 attempts > max_attempts");

            // 4e. 状态一致性约束：TAKEN_OVER 必须有 takeover 字段
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('ffffffff-ffff-ffff-ffff-111111111111',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'ffffffff-ffff-ffff-ffff-222222222222', 'AGENT_RUN', 'x',"
                            + " 'AGENT', 'TAKEN_OVER', 1, 10, false)"),
                    "TAKEN_OVER 无 takeover 字段必须被拒绝");

            // 4f. 状态一致性约束：RETRY_SUBMITTED 必须有 retry_task_id
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable)"
                            + " VALUES ('ffffffff-ffff-ffff-ffff-333333333333',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " 'ffffffff-ffff-ffff-ffff-444444444444', 'AGENT_RUN', 'x',"
                            + " 'AGENT', 'RETRY_SUBMITTED', 1, 10, false)"),
                    "RETRY_SUBMITTED 无 retry_task_id 必须被拒绝");

            // 4g. 合法 TAKEN_OVER 行可插入
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                    + "  business_domain, status, attempts, max_attempts, retryable,"
                    + "  takeover_by, takeover_at, takeover_work_item_id)"
                    + " VALUES ('ffffffff-ffff-ffff-ffff-555555555555',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " 'ffffffff-ffff-ffff-ffff-666666666666', 'AGENT_RUN', 'x',"
                    + " 'AGENT', 'TAKEN_OVER', 1, 10, true,"
                    + " '11111111-1111-1111-1111-111111111111', NOW(),"
                    + " '22222222-2222-2222-2222-222222222222')");

            // 4h. 合法 RETRY_SUBMITTED 行可插入
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                    + "  business_domain, status, attempts, max_attempts, retryable,"
                    + "  retry_task_id)"
                    + " VALUES ('ffffffff-ffff-ffff-ffff-777777777777',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " 'ffffffff-ffff-ffff-ffff-888888888888', 'AGENT_RUN', 'x',"
                    + " 'AGENT', 'RETRY_SUBMITTED', 2, 10, true,"
                    + " '33333333-3333-3333-3333-333333333333')");

            // 4i. RLS 生效
            assertRlsForced(st, "failed_task");

            // 4j. 不可删除 trigger 生效
            assertThrows(SQLException.class, () -> st.execute(
                    "DELETE FROM failed_task WHERE id = 'aaaaaaaa-aaaa-aaaa-aaaa-111111111111'"),
                    "trg_failed_task_no_delete 必须阻止 DELETE");

            // 4k. 旧索引已删除，新索引存在
            assertIndexNotExists(st, "idx_failed_task_tenant_status");
            assertIndexExists(st, "idx_failed_task_status_list");
            assertIndexExists(st, "idx_failed_task_retryable_list");

            // 4l. 种子保留
            assertSeedPresent(st);
        }
    }

    @Test
    void failedTaskStatusConsistencyConstraintsEnforced() throws SQLException {
        // 验证 TAKEN_OVER 有完整 takeover 字段、RETRY_SUBMITTED/RECOVERED 有 retry_task_id 时可插入
        migrate();
        try (Connection conn = superUserConnection(); Statement st = conn.createStatement()) {
            // TAKEN_OVER with full takeover fields → OK
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                    + "  business_domain, status, attempts, max_attempts, retryable,"
                    + "  takeover_by, takeover_at, takeover_work_item_id, version)"
                    + " VALUES ('11111111-aaaa-bbbb-cccc-111111111111',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " '11111111-aaaa-bbbb-cccc-222222222222', 'AGENT_RUN', 'agent_run',"
                    + " 'AGENT', 'TAKEN_OVER', 1, 10, true,"
                    + " '11111111-1111-1111-1111-111111111111', NOW(),"
                    + " '22222222-2222-2222-2222-222222222222', 1)");

            // TAKEN_OVER without takeover_by → FAIL
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable,"
                            + "  takeover_at, takeover_work_item_id, version)"
                            + " VALUES ('11111111-aaaa-bbbb-cccc-333333333333',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " '11111111-aaaa-bbbb-cccc-444444444444', 'AGENT_RUN', 'agent_run',"
                            + " 'AGENT', 'TAKEN_OVER', 1, 10, true,"
                            + " NOW(), '33333333-3333-3333-3333-333333333333', 1)"),
                    "TAKEN_OVER without takeover_by must be rejected");

            // TAKEN_OVER without takeover_work_item_id → FAIL
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable,"
                            + "  takeover_by, takeover_at, version)"
                            + " VALUES ('11111111-aaaa-bbbb-cccc-555555555555',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " '11111111-aaaa-bbbb-cccc-666666666666', 'AGENT_RUN', 'agent_run',"
                            + " 'AGENT', 'TAKEN_OVER', 1, 10, true,"
                            + " '11111111-1111-1111-1111-111111111111', NOW(), 1)"),
                    "TAKEN_OVER without takeover_work_item_id must be rejected");

            // RETRY_SUBMITTED with retry_task_id → OK
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                    + "  business_domain, status, attempts, max_attempts, retryable,"
                    + "  retry_task_id, version)"
                    + " VALUES ('11111111-aaaa-bbbb-cccc-777777777777',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " '11111111-aaaa-bbbb-cccc-888888888888', 'AGENT_RUN', 'agent_run',"
                    + " 'AGENT', 'RETRY_SUBMITTED', 2, 10, true,"
                    + " '44444444-4444-4444-4444-444444444444', 1)");

            // RECOVERED with retry_task_id → OK
            st.execute("INSERT INTO failed_task"
                    + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                    + "  business_domain, status, attempts, max_attempts, retryable,"
                    + "  retry_task_id, version)"
                    + " VALUES ('11111111-aaaa-bbbb-cccc-999999999999',"
                    + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                    + " '22222222-aaaa-bbbb-cccc-111111111111', 'AGENT_RUN', 'agent_run',"
                    + " 'AGENT', 'RECOVERED', 1, 10, false,"
                    + " '44444444-4444-4444-4444-444444444444', 1)");

            // RECOVERED without retry_task_id → FAIL
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable,"
                            + "  version)"
                            + " VALUES ('22222222-aaaa-bbbb-cccc-222222222222',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " '22222222-aaaa-bbbb-cccc-333333333333', 'AGENT_RUN', 'agent_run',"
                            + " 'AGENT', 'RECOVERED', 1, 10, false, 1)"),
                    "RECOVERED without retry_task_id must be rejected");

            // takeover_work_item_id uniqueness
            assertThrows(SQLException.class, () -> st.execute(
                    "INSERT INTO failed_task"
                            + " (id, tenant_id, community_id, source_id, source_type, task_type,"
                            + "  business_domain, status, attempts, max_attempts, retryable,"
                            + "  takeover_by, takeover_at, takeover_work_item_id, version)"
                            + " VALUES ('33333333-aaaa-bbbb-cccc-111111111111',"
                            + " '" + SEED_TENANT_ID + "', '" + SEED_COMMUNITY_ID + "',"
                            + " '33333333-aaaa-bbbb-cccc-222222222222', 'AGENT_RUN', 'agent_run',"
                            + " 'AGENT', 'TAKEN_OVER', 1, 10, true,"
                            + " '11111111-1111-1111-1111-111111111111', NOW(),"
                            + " '22222222-2222-2222-2222-222222222222', 1)"),
                    "uq_failed_task_takeover_work_item must reject duplicate takeover_work_item_id");
        }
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

    /** V3 种子数据必须存在（TEST-MIG-002 增量升级不丢数据）。 */
    private static void assertSeedPresent(Statement st) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT count(*) FROM tenant WHERE id = '" + SEED_TENANT_ID + "'")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1), "种子 Tenant 必须存在");
        }
        try (ResultSet rs = st.executeQuery(
                "SELECT count(*) FROM community WHERE id = '" + SEED_COMMUNITY_ID + "'")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1), "种子 Community 必须存在");
        }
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

    private static void assertIndexExists(Statement st, String index) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT to_regclass('public." + index + "')")) {
            assertTrue(rs.next());
            assertNotNull(rs.getObject(1), "索引 " + index + " 必须存在");
        }
    }

    /** 全量唯一约束：conname 存在且 contype='u'。 */
    private static void assertUniqueConstraint(Statement st, String constraint) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT 1 FROM pg_constraint WHERE conname = '" + constraint + "' AND contype = 'u'")) {
            assertTrue(rs.next(), "唯一约束 " + constraint + " 必须存在");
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

    private static void assertConstraintExists(Statement st, String constraint) throws SQLException {
        try (ResultSet rs = st.executeQuery("SELECT 1 FROM pg_constraint WHERE conname = '" + constraint + "'")) {
            assertTrue(rs.next(), "约束 " + constraint + " 必须存在");
        }
    }

    private static void assertColumnExists(Statement st, String table, String column) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT 1 FROM information_schema.columns"
                        + " WHERE table_name = '" + table + "' AND column_name = '" + column + "'")) {
            assertTrue(rs.next(), "列 " + table + "." + column + " 必须存在");
        }
    }

    private static void assertColumnNotExists(Statement st, String table, String column) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT 1 FROM information_schema.columns"
                        + " WHERE table_name = '" + table + "' AND column_name = '" + column + "'")) {
            assertFalse(rs.next(), "列 " + table + "." + column + " 必须不存在");
        }
    }

    private static void assertIndexNotExists(Statement st, String index) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT to_regclass('public." + index + "')")) {
            assertTrue(rs.next());
            assertNull(rs.getObject(1), "索引 " + index + " 必须不存在");
        }
    }
}
