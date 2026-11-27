package com.propertyagent.server.security;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import jakarta.servlet.http.Cookie;
import io.minio.MinioClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.propertyagent.server.shared.ServiceAuthSigner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 跨 Tenant 越权负向收口（TEST-SEC-001~003，Quality Spec §10，P003-M2-5 步骤 6）。
 *
 * <p>三入口（内部账号 / 业主 / 导入）对 B 租户对象全部返回统一不泄露存在性响应，
 * 与"对象不存在"响应逐字段一致（status/code/type/detail）；越权拒绝路径输出
 * 结构化安全日志（M2 口径：warn 日志，审计表 M8 落地，假设 1）。</p>
 *
 * <p>实现注记（与契约/实现核对结果）：业主（ROLE-005）没有任何携带对象 ID 的业务端点
 * （仅 owner/me、owner/logout），访问内部端点被 SecurityConfig 授权层 403 拦截
 * （先于 Service 层，无 RLS 查询）；因此 TEST-SEC-002 按"相同角色路径下
 * 越权对象与不存在对象响应逐字段一致（403）"验证不泄露存在性，
 * 404 语义的逐字段一致性由 TEST-SEC-001/003（ROLE-001 有端点权限）覆盖。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SecurityIsolationIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    /** Tenant B：隔离断言对象（AC-003，NFR-SEC-004）。 */
    private static final String TENANT_B_ID = "dddddddd-dddd-dddd-dddd-dddddddddddd";
    private static final String COMMUNITY_B_ID = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
    private static final String BUILDING_B_ID = "ffffffff-ffff-ffff-ffff-ffffffffffff";
    private static final String UNIT_B_ID = "11111111-2222-3333-4444-555555555555";
    private static final String CONTACT_B_ID = "11111111-3333-4444-5555-666666666666";
    private static final String ACCOUNT_B_ID = "11111111-4444-5555-6666-777777777777";
    private static final String BATCH_B_ID = "11111111-5555-6666-7777-888888888888";
    private static final String ARTICLE_B_ID = "11111111-6666-7777-8888-999999999999";
    private static final String CONV_B_ID = "11111111-7777-8888-9999-aaaaaaaaaaaa";
    private static final String MSG_B_ID = "11111111-8888-9999-aaaa-bbbbbbbbbbbb";
    private static final String BILL_B_ID = "11111111-9999-aaaa-bbbb-cccccccccccc";

    /** Tenant A 夹具（对象 ID 用于对照"不存在"）。 */
    private static final String BUILDING_A_ID = "33333333-3333-3333-3333-333333333333";
    private static final String UNIT_A_ID = "44444444-4444-4444-4444-444444444444";
    private static final String CONTACT_A_ID = "77777777-7777-7777-7777-777777777777";
    private static final String ACCOUNT_A_ID = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String ARTICLE_A_ID = "55555555-5555-5555-5555-555555555555";
    private static final String CONV_A_ID = "66666666-6666-6666-6666-666666666666";
    private static final String MSG_A_ID = "88888888-8888-8888-8888-888888888888";
    private static final String BILL_A_ID = "99999999-9999-9999-9999-999999999999";

    /** Tenant A 第二业主（同租户非本人越权测试）。 */
    private static final String CONTACT_A2_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeee1";
    private static final String ACCOUNT_A2_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeee2";
    private static final String CONV_A2_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeee3";
    private static final String MSG_A2_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeee4";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String ADMIN_PASSWORD = "Admin@2026";
    private static final String OWNER_A_PHONE = "13800000001";
    private static final String OWNER_PASSWORD = "Owner@2026";

    /** Argon2 生成慢，同密码只编码一次。 */
    private static final Map<String, String> HASH_CACHE = new ConcurrentHashMap<>();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> SEED_TENANT_ID);
        registry.add("app.seed.community-id", () -> SEED_COMMUNITY_ID);
        // 关闭 @Scheduled：本测试只做 HTTP 越权断言，不驱动 Worker
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    /** MinIO mock：importjob 依赖 bean（本测试仅访问元数据，不触发对象读写）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        // DDL 清表（CASCADE 级联清子表；不触发 message 不可变 DML 触发器）；
        // 不动 tenant/community 种子行（V3）。
        seedJdbc.execute("TRUNCATE TABLE audit_event, conversation_control_event, intent, message, conversation,"
                + " knowledge_article_event, knowledge_article, bill,"
                + " idempotency_record, property_owner_binding, owner_contact_unit, property_unit,"
                + " building, owner_account, owner_contact, role_assignment, internal_account,"
                + " import_error, import_batch, agent_run,"
                + " spring_session_attributes, spring_session CASCADE");

        // 跨租户场景所需的 Tenant B（RLS 下超级用户写入不受限）。
        // tenant 表不在 TRUNCATE 列表（V3 基线种子需保留），故显式清理自建的 Tenant B。
        seedJdbc.update("DELETE FROM community WHERE tenant_id = ?", UUID.fromString(TENANT_B_ID));
        seedJdbc.update("DELETE FROM tenant WHERE id = ?", UUID.fromString(TENANT_B_ID));
        seedJdbc.update("INSERT INTO tenant (id, name, status) VALUES (?, '租户 B', 'ACTIVE')",
                UUID.fromString(TENANT_B_ID));
        seedJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, 'B 小区', 'ACTIVE')",
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(TENANT_B_ID));
        seedJdbc.update(
                "INSERT INTO building (id, tenant_id, community_id, name, code)"
                        + " VALUES (?, ?, ?, 'B 楼', 'BB01')",
                UUID.fromString(BUILDING_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID));
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, 'B-101', 80.00, 0)",
                UUID.fromString(UNIT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(BUILDING_B_ID));
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, '赵六', '13800000020', 0)",
                UUID.fromString(CONTACT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID));
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.fromString(ACCOUNT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(CONTACT_B_ID),
                "13800000020", hash(OWNER_PASSWORD));
        seedJdbc.update(
                "INSERT INTO import_batch (id, tenant_id, community_id, file_name, template_version,"
                        + " status, object_key, total_rows, version)"
                        + " VALUES (?, ?, ?, 'b.xlsx', 'v1', 'READY', 'tenant/b/imports/b.xlsx', 1, 0)",
                UUID.fromString(BATCH_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID));

        // Tenant A：ROLE-001 管理员 + 台账夹具 + 业主账号/绑定
        seedJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, 'A 小区', 'ACTIVE')"
                        + " ON CONFLICT (id) DO UPDATE SET name = 'A 小区', status = 'ACTIVE'",
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(SEED_TENANT_ID));
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                ADMIN_USERNAME, "种子管理员", hash(ADMIN_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')",
                UUID.randomUUID(), ADMIN_USERNAME, UUID.fromString(SEED_TENANT_ID));
        seedJdbc.update(
                "INSERT INTO building (id, tenant_id, community_id, name, code)"
                        + " VALUES (?, ?, ?, 'A 楼', 'A01')",
                UUID.fromString(BUILDING_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, 'A-101', 89.50, 0)",
                UUID.fromString(UNIT_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(BUILDING_A_ID));
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, '张三', '13800000001', 0)",
                UUID.fromString(CONTACT_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.fromString(ACCOUNT_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(CONTACT_A_ID),
                OWNER_A_PHONE, hash(OWNER_PASSWORD));
        seedJdbc.update(
                "INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from, version)"
                        + " VALUES (?, ?, ?, ?, ?, TRUE, ?, 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(UNIT_A_ID), UUID.fromString(ACCOUNT_A_ID), LocalDate.of(2026, 1, 1));
        seedJdbc.update(
                "INSERT INTO import_batch (id, tenant_id, community_id, file_name, template_version,"
                        + " status, object_key, total_rows, version)"
                        + " VALUES (?, ?, ?, 'a.xlsx', 'v1', 'READY', 'tenant/a/imports/a.xlsx', 1, 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));

        // Tenant A M3 资源：知识条目、对话、消息、账单
        seedPublishedArticle(ARTICLE_A_ID, SEED_TENANT_ID, SEED_COMMUNITY_ID,
                "A 知识条目", "A 内容", ACCOUNT_A_ID, "page-security-a");
        seedJdbc.update(
                "INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status, control_state, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())",
                UUID.fromString(CONV_A_ID), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(ACCOUNT_A_ID));
        seedJdbc.update(
                "INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name, channel, content, created_at)"
                        + " VALUES (?, ?, ?, ?, 'OWNER', ?, '张三', 'OWNER_WEB', 'A 消息内容', NOW())",
                UUID.fromString(MSG_A_ID), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(CONV_A_ID), UUID.fromString(ACCOUNT_A_ID));
        seedJdbc.update(
                "INSERT INTO bill (id, tenant_id, community_id, unit_id, fee_type, amount, paid_amount, unpaid_amount, period_start, period_end, due_date, status, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'PROPERTY_FEE', 1000.00, 500.00, 500.00, '2026-01-01', '2026-01-31', '2026-02-15', 'CONFIRMED_UNPAID', 0, NOW(), NOW())",
                UUID.fromString(BILL_A_ID), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(UNIT_A_ID));

        // Tenant A 第二业主（同租户非本人越权测试）
        seedJdbc.update(
                "INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)"
                        + " VALUES (?, ?, ?, '李四', '13800000002', 0)",
                UUID.fromString(CONTACT_A2_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update(
                "INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, '13800000002', ?, 'ACTIVE', 0)",
                UUID.fromString(ACCOUNT_A2_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(CONTACT_A2_ID),
                hash(OWNER_PASSWORD));
        seedJdbc.update(
                "INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status, control_state, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())",
                UUID.fromString(CONV_A2_ID), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(ACCOUNT_A2_ID));
        seedJdbc.update(
                "INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name, channel, content, created_at)"
                        + " VALUES (?, ?, ?, ?, 'OWNER', ?, '李四', 'OWNER_WEB', 'A2 消息内容', NOW())",
                UUID.fromString(MSG_A2_ID), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                UUID.fromString(CONV_A2_ID), UUID.fromString(ACCOUNT_A2_ID));

        // Tenant B M3 资源：知识条目、对话、消息、账单
        seedPublishedArticle(ARTICLE_B_ID, TENANT_B_ID, COMMUNITY_B_ID,
                "B 知识条目", "B 内容", ACCOUNT_B_ID, "page-security-b");
        seedJdbc.update(
                "INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status, control_state, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())",
                UUID.fromString(CONV_B_ID), UUID.fromString(TENANT_B_ID), UUID.fromString(COMMUNITY_B_ID),
                UUID.fromString(ACCOUNT_B_ID));
        seedJdbc.update(
                "INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type, sender_id, sender_name, channel, content, created_at)"
                        + " VALUES (?, ?, ?, ?, 'OWNER', ?, '赵六', 'OWNER_WEB', 'B 消息内容', NOW())",
                UUID.fromString(MSG_B_ID), UUID.fromString(TENANT_B_ID), UUID.fromString(COMMUNITY_B_ID),
                UUID.fromString(CONV_B_ID), UUID.fromString(ACCOUNT_B_ID));
        seedJdbc.update(
                "INSERT INTO bill (id, tenant_id, community_id, unit_id, fee_type, amount, paid_amount, unpaid_amount, period_start, period_end, due_date, status, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'PROPERTY_FEE', 800.00, 0.00, 800.00, '2026-01-01', '2026-01-31', '2026-02-15', 'CONFIRMED_UNPAID', 0, NOW(), NOW())",
                UUID.fromString(BILL_B_ID), UUID.fromString(TENANT_B_ID), UUID.fromString(COMMUNITY_B_ID),
                UUID.fromString(UNIT_B_ID));
    }

    /** P018 V49 夹具：PUBLISHED 知识页需同时具备修订版、published_version_id 与受众。 */
    private void seedPublishedArticle(String articleId, String tenantId, String communityId,
                                      String title, String content, String createdBy, String slug) {
        UUID versionId = UUID.randomUUID();
        seedJdbc.update("INSERT INTO knowledge_article"
                        + " (id, tenant_id, community_id, slug, title, content, status, version,"
                        + " created_by, created_at, updated_by, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'DRAFT', 1, ?, NOW(), ?, NOW())",
                UUID.fromString(articleId), UUID.fromString(tenantId), UUID.fromString(communityId),
                slug, title, content, UUID.fromString(createdBy), UUID.fromString(createdBy));
        seedJdbc.update("INSERT INTO knowledge_article_version"
                        + " (id, tenant_id, community_id, article_id, version_no, title, content_md,"
                        + " content_hash, status, source_kind, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 1, ?, ?, ?, 'PUBLISHED', 'MANUAL', NOW(), NOW())",
                versionId, UUID.fromString(tenantId), UUID.fromString(communityId),
                UUID.fromString(articleId), title, content, "0".repeat(64));
        seedJdbc.update("UPDATE knowledge_article SET status = 'PUBLISHED', published_version_id = ? WHERE id = ?",
                versionId, UUID.fromString(articleId));
        seedJdbc.update("INSERT INTO knowledge_article_audience"
                        + " (tenant_id, community_id, article_id, audience, allowed_roles)"
                        + " VALUES (?, ?, ?, 'OWNER', NULL)",
                UUID.fromString(tenantId), UUID.fromString(communityId), UUID.fromString(articleId));
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- TEST-SEC-001：内部账号入口跨 Tenant 越权 ----------

    @Test
    void internalAccountCannotReadTenantBObjects(CapturedOutput output) throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // A 租户 ROLE-001 访问 B 租户对象 → 全部 404 NOT_FOUND（RLS 0 行，不泄露存在性）
        assertNotFound(getOwnerAccount(admin, ACCOUNT_B_ID), "getOwnerAccount(B)");
        assertNotFound(getOwnerAccount(admin, UUID.randomUUID().toString()), "getOwnerAccount(不存在)");
        assertNotFound(getInternalAccount(admin, ACCOUNT_B_ID), "getInternalAccount(B)");
        assertNotFound(listUnitBindings(admin, UNIT_B_ID), "listUnitBindings(B)");

        // B 租户对象与不存在对象响应逐字段一致（AC-003）
        JsonNode bResponse = readJson(getOwnerAccount(admin, ACCOUNT_B_ID));
        JsonNode missingResponse = readJson(getOwnerAccount(admin, UUID.randomUUID().toString()));
        assertEqualsFields(bResponse, missingResponse, "越权与不存在必须逐字段一致");
        assertEquals("NOT_FOUND", bResponse.get("code").asText());
        assertEquals("urn:problem:not_found", bResponse.get("type").asText());
        assertEquals(404, bResponse.get("status").asInt());

        // 安全事件日志（M2 口径结构化日志，假设 1）：含 operatorId/targetId/action/result=DENIED
        assertTrue(output.getOut().contains("security_event"),
                "越权拒绝必须输出 security_event 日志");
        assertTrue(output.getOut().contains("result=DENIED"), "日志必须含 result=DENIED");
        assertTrue(output.getOut().contains("targetId=" + ACCOUNT_B_ID),
                "日志 targetId 必须为请求传入的 B 账号 UUID");
        assertTrue(output.getOut().contains("action=getOwnerAccount"), "日志必须含 action");
    }

    @Test
    void internalAccountCannotWriteTenantBObjects(CapturedOutput output) throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        assertNotFound(updateOwnerAccount(admin, ACCOUNT_B_ID, "13800000033"), "updateOwnerAccount(B)");
        assertNotFound(disableOwnerAccount(admin, ACCOUNT_B_ID), "disableOwnerAccount(B)");
        // createOwnerAccount 引用 B 租户联系人 → 404（identity 只读引用 owner_contact）
        assertNotFound(createOwnerAccount(admin, CONTACT_B_ID, "13800000034"), "createOwnerAccount(contact=B)");

        assertTrue(output.getOut().contains("security_event")
                && output.getOut().contains("result=DENIED"),
                "写路径越权拒绝必须输出 security_event 日志");
        assertTrue(output.getOut().contains("targetType=owner_contact")
                && output.getOut().contains("targetId=" + CONTACT_B_ID),
                "createOwnerAccount 拒绝日志必须含 B 联系人 targetId");
    }

    // ---------- TEST-SEC-002：业主入口（无对象 ID 端点，403 统一不泄露） ----------

    @Test
    void ownerCannotProbeTenantBObjectsAndGetsUniformForbidden() throws Exception {
        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);

        // 业主没有任何携带对象 ID 的业务端点（实现注记）；内部端点授权层 403 先于 RLS
        MockHttpServletResponse bResponse = getOwnerAccount(owner, ACCOUNT_B_ID);
        MockHttpServletResponse missingResponse = getOwnerAccount(owner, UUID.randomUUID().toString());
        assertEquals(403, bResponse.getStatus());
        assertEqualsFields(readJson(bResponse), readJson(missingResponse),
                "业主越权与不存在的 403 响应必须逐字段一致（不泄露对象存在性）");
        assertEquals("FORBIDDEN", readJson(bResponse).get("code").asText());

        // 对照：me() 只返回本人数据（B 租户数据不可见，BR-002/BR-007）
        MvcResult me = mockMvc.perform(get("/api/v1/auth/owner/me").with(withXsrf(owner)))
                .andExpect(status().isOk()).andReturn();
        JsonNode meBody = readJson(me);
        assertEquals(ACCOUNT_A_ID, meBody.get("ownerAccountId").asText());
        assertEquals(1, meBody.get("units").size());
        assertEquals(UNIT_A_ID, meBody.get("units").get(0).get("unitId").asText(),
                "不得返回 B 租户房屋");
    }

    // ---------- TEST-SEC-003：导入入口跨 Tenant 越权 ----------

    @Test
    void importEntryCannotTouchTenantBBatches() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        assertNotFound(getImportBatch(admin, BATCH_B_ID), "getImportBatch(B)");
        assertNotFound(listImportErrors(admin, BATCH_B_ID), "listImportErrors(B)");
        assertNotFound(confirmImport(admin, BATCH_B_ID), "confirmImport(B)");
        assertNotFound(revalidateImport(admin, BATCH_B_ID), "revalidateImport(B)");

        // 越权与不存在逐字段一致
        JsonNode bResponse = readJson(getImportBatch(admin, BATCH_B_ID));
        JsonNode missingResponse = readJson(getImportBatch(admin, UUID.randomUUID().toString()));
        assertEqualsFields(bResponse, missingResponse, "导入越权与不存在必须逐字段一致");
        assertEquals("NOT_FOUND", bResponse.get("code").asText());

        // 对照：A 租户自己的批次可读（200，隔离不误伤）
        String aBatchId = seedJdbc.queryForObject(
                "SELECT id FROM import_batch WHERE tenant_id = ? LIMIT 1",
                String.class, UUID.fromString(SEED_TENANT_ID));
        assertNotNull(aBatchId);
        assertEquals(200, getImportBatch(admin, aBatchId).getStatus());
    }

    // ---------- 10.b：导入批次历史集合路由仅 ROLE-001（FR-ADM-012） ----------

    @Test
    void importHistoryListRequiresRole001() throws Exception {
        // 集合历史 GET 不继承批次详情的 ROLE-001/002/003 通配：其他内部角色一律 403
        seedInternalAccount("iso-agent", "Agent@2026", "ROLE-002");
        seedInternalAccount("iso-staff", "Staff@2026", "ROLE-003");
        seedInternalAccount("iso-repair", "Repair@2026", "ROLE-004");
        Auth agent = authenticate("iso-agent", "Agent@2026");
        Auth staff = authenticate("iso-staff", "Staff@2026");
        Auth repair = authenticate("iso-repair", "Repair@2026");
        assertEquals(403, mockMvc.perform(get("/api/v1/imports").with(withXsrf(agent)))
                .andReturn().getResponse().getStatus(), "ROLE-002 历史列表 403");
        assertEquals(403, mockMvc.perform(get("/api/v1/imports").with(withXsrf(staff)))
                .andReturn().getResponse().getStatus(), "ROLE-003 历史列表 403");
        assertEquals(403, mockMvc.perform(get("/api/v1/imports").with(withXsrf(repair)))
                .andReturn().getResponse().getStatus(), "ROLE-004 历史列表 403");

        // 未认证 401
        assertEquals(401, mockMvc.perform(get("/api/v1/imports"))
                .andReturn().getResponse().getStatus(), "匿名历史列表 401");

        // 对照：ROLE-001 正常 200（精确 matcher 不误伤合法角色）
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        assertEquals(200, mockMvc.perform(get("/api/v1/imports").with(withXsrf(admin)))
                .andReturn().getResponse().getStatus(), "ROLE-001 历史列表 200");
    }

    // ---------- 10.c：映射预检仅 ROLE-001（FR-ADM-007/AC-046） ----------

    @Test
    void mappingPreviewRequiresRole001() throws Exception {
        seedInternalAccount("iso-agent-p", "Agent@2026", "ROLE-002");
        seedInternalAccount("iso-staff-p", "Staff@2026", "ROLE-003");
        seedInternalAccount("iso-repair-p", "Repair@2026", "ROLE-004");
        Auth agent = authenticate("iso-agent-p", "Agent@2026");
        Auth staff = authenticate("iso-staff-p", "Staff@2026");
        Auth repair = authenticate("iso-repair-p", "Repair@2026");
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        MockMultipartFile probe = new MockMultipartFile("file", "probe.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[]{0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0});

        assertEquals(403, mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(probe)
                        .with(withXsrf(agent))).andReturn().getResponse().getStatus(),
                "ROLE-002 预检 403");
        assertEquals(403, mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(probe)
                        .with(withXsrf(staff))).andReturn().getResponse().getStatus(),
                "ROLE-003 预检 403");
        assertEquals(403, mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(probe)
                        .with(withXsrf(repair))).andReturn().getResponse().getStatus(),
                "ROLE-004 预检 403");

        // 匿名 401（携带有效 CSRF、无 SESSION 会话：未认证 → UNAUTHENTICATED）
        MvcResult anonymous = mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(probe)
                        .cookie(new Cookie("XSRF-TOKEN", admin.xsrfToken()))
                        .header("X-XSRF-TOKEN", admin.xsrfToken()))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals("UNAUTHENTICATED", readJson(anonymous).get("code").asText());

        // ROLE-001 通过授权层：文件本身非法 → 400 INVALID_FILE（而非 403）
        MvcResult authorized = mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(probe)
                        .with(withXsrf(admin)))
                .andReturn();
        assertEquals(400, authorized.getResponse().getStatus(),
                "ROLE-001 预检通过授权，按文件内容返回 400");
        assertEquals("INVALID_FILE", readJson(authorized).get("code").asText());
    }

    // ---------- 04.b：台账最近编辑时间仅 ROLE-001/002（FR-ADM-013，TEST-SEC-014） ----------

    @Test
    void ledgerLastEditRequiresRole001Or002() throws Exception {
        seedInternalAccount("iso-ledger-staff", "Staff@2026", "ROLE-003");
        seedInternalAccount("iso-ledger-repair", "Repair@2026", "ROLE-004");
        seedInternalAccount("iso-ledger-agent", "Agent@2026", "ROLE-002");
        Auth staff = authenticate("iso-ledger-staff", "Staff@2026");
        Auth repair = authenticate("iso-ledger-repair", "Repair@2026");
        Auth agent = authenticate("iso-ledger-agent", "Agent@2026");

        // ROLE-003/004 一律 403：精确 matcher 不继承 getCommunity 的 ROLE-003/004 通配
        assertEquals(403, mockMvc.perform(get("/api/v1/community/last-edit").with(withXsrf(staff)))
                .andReturn().getResponse().getStatus(), "ROLE-003 最近编辑时间 403");
        assertEquals(403, mockMvc.perform(get("/api/v1/community/last-edit").with(withXsrf(repair)))
                .andReturn().getResponse().getStatus(), "ROLE-004 最近编辑时间 403");

        // ROLE-002 可读（契约 x-roles ROLE-001/002）
        assertEquals(200, mockMvc.perform(get("/api/v1/community/last-edit").with(withXsrf(agent)))
                .andReturn().getResponse().getStatus(), "ROLE-002 最近编辑时间 200");

        // 未认证 401
        assertEquals(401, mockMvc.perform(get("/api/v1/community/last-edit"))
                .andReturn().getResponse().getStatus(), "匿名最近编辑时间 401");

        // 对照：ROLE-001 正常 200
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        assertEquals(200, mockMvc.perform(get("/api/v1/community/last-edit").with(withXsrf(admin)))
                .andReturn().getResponse().getStatus(), "ROLE-001 最近编辑时间 200");
    }

    @Test
    void ledgerLastEditDoesNotLeakTenantBLedgerTimestamps() throws Exception {
        // 跨 Tenant 隔离负向（TEST-SEC-014）：Tenant B 台账 updated_at 显式设为远期哨兵，
        // A 租户的最近编辑时间聚合不得包含该时间；同 Tenant 内 V1 单 Community（BR-006），
        // community 维度与 tenant 维度在聚合 SQL 的显式条件中一并覆盖。
        java.time.Instant sentinel = java.time.Instant.parse("2031-01-01T00:00:00Z");
        seedJdbc.update("UPDATE community SET updated_at = '2031-01-01T00:00:00Z' WHERE tenant_id = ?",
                UUID.fromString(TENANT_B_ID));
        seedJdbc.update("UPDATE building SET updated_at = '2031-01-01T00:00:00Z' WHERE tenant_id = ?",
                UUID.fromString(TENANT_B_ID));
        seedJdbc.update("UPDATE property_unit SET updated_at = '2031-01-01T00:00:00Z' WHERE tenant_id = ?",
                UUID.fromString(TENANT_B_ID));

        // 防种子失效：确认 B 范围内远期哨兵行确实存在（B 楼 1 行 + B-101 1 行）
        Long sentinelRows = seedJdbc.queryForObject(
                "SELECT COUNT(*) FROM building WHERE tenant_id = ? AND updated_at >= '2031-01-01T00:00:00Z'",
                Long.class, UUID.fromString(TENANT_B_ID));
        assertEquals(1L, sentinelRows, "哨兵行必须存在，否则本测试失去证明力");

        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        MvcResult result = mockMvc.perform(get("/api/v1/community/last-edit").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        java.time.Instant lastEdit = java.time.Instant.parse(
                readJson(result).get("lastEditedAt").asText());
        assertTrue(lastEdit.isBefore(sentinel),
                "A 租户最近编辑时间不得包含 Tenant B 的台账时间");
    }

    private void seedInternalAccount(String username, String password, String role) {
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                username, username, hash(password));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, ?)",
                UUID.randomUUID(), username, UUID.fromString(SEED_TENANT_ID), role);
    }

    // ---------- 发现 19 回归：无契约 GET 路径返回 405（P003-FIX19） ----------

    @Test
    void uncontractedGetPathsReturnMethodNotAllowed() throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 发现 19 回归：GET 访问仅契约 PUT 的端点路径（模式命中、方法不匹配），
        // 此前被 GlobalExceptionHandler 的 Exception 兜底成 500；现应统一 405。
        for (String path : List.of(
                "/api/v1/buildings/" + UUID.randomUUID(),
                "/api/v1/units/" + UUID.randomUUID(),
                "/api/v1/owner-contacts/" + UUID.randomUUID())) {
            MockHttpServletResponse response = mockMvc.perform(get(path).with(withXsrf(admin)))
                    .andExpect(status().isMethodNotAllowed())
                    .andReturn().getResponse();
            assertEquals(405, readJson(response).get("status").asInt(), path + " 必须 405");
            assertEquals("请求方法不支持", readJson(response).get("detail").asText(), path + " detail 统一文案");
            assertTrue(response.getHeader("Allow") != null
                    && response.getHeader("Allow").contains("PUT"), path + " 必须带 Allow 头");
        }

        // 对照：完全无模式的路径仍 404（NoResourceFound 分支不受影响）
        MockHttpServletResponse missing = mockMvc.perform(get("/api/v1/no-such-path").with(withXsrf(admin)))
                .andExpect(status().isNotFound())
                .andReturn().getResponse();
        assertEquals("资源不存在", readJson(missing).get("detail").asText(), "无模式路径必须保持 404");
    }

    // ---------- 辅助 ----------

    private void assertNotFound(MockHttpServletResponse response, String label) throws Exception {
        assertEquals(404, response.getStatus(), label + " 必须 404 NOT_FOUND");
        JsonNode body = readJson(response);
        assertEquals("NOT_FOUND", body.get("code").asText());
        assertEquals("urn:problem:not_found", body.get("type").asText());
    }

    /** 逐字段一致（status/code/type/detail，AC-003：禁止只断言 status）。 */
    private void assertEqualsFields(JsonNode a, JsonNode b, String message) {
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(a.get(field).asText(), b.get(field).asText(), message + "：" + field);
        }
    }

    private MockHttpServletResponse getOwnerAccount(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/owner-accounts/" + id).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse updateOwnerAccount(Auth auth, String id, String phone) throws Exception {
        return mockMvc.perform(put("/api/v1/owner-accounts/" + id).with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse disableOwnerAccount(Auth auth, String id) throws Exception {
        return mockMvc.perform(post("/api/v1/owner-accounts/" + id + "/disable").with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse createOwnerAccount(Auth auth, String contactId, String phone)
            throws Exception {
        return mockMvc.perform(post("/api/v1/owner-accounts").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactId\":\"" + contactId + "\",\"phone\":\"" + phone
                                + "\",\"password\":\"Owner@2026\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse getInternalAccount(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/accounts/" + id).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse listUnitBindings(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/units/" + id + "/bindings").with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse getImportBatch(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/imports/" + id).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse listImportErrors(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/imports/" + id + "/errors").with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse confirmImport(Auth auth, String id) throws Exception {
        return mockMvc.perform(post("/api/v1/imports/" + id + "/confirm").with(withXsrf(auth))
                        .header("Idempotency-Key", "confirm:" + id)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse revalidateImport(Auth auth, String id) throws Exception {
        return mockMvc.perform(post("/api/v1/imports/" + id + "/revalidate").with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MvcResult ownerLogin(String phone, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
    }

    /** 内部账号登录并建立 Auth（SESSION + XSRF-TOKEN）。 */
    private Auth authenticate(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + username);
        return new Auth(sessionIdFrom(result),
                result.getResponse().getCookie("XSRF-TOKEN").getValue());
    }

    /** 业主登录并建立 Auth。 */
    private Auth authenticateOwner(String phone, String password) throws Exception {
        MvcResult result = ownerLogin(phone, password);
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + phone);
        return new Auth(sessionIdFrom(result),
                result.getResponse().getCookie("XSRF-TOKEN").getValue());
    }

    private static String sessionIdFrom(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("SESSION");
        assertNotNull(cookie, "响应必须带 SESSION cookie");
        return cookie.getValue();
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId()),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken());
            return request;
        };
    }

    private JsonNode readJson(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    // ---------- TEST-SEC-001 扩展：M3 内部入口跨 Tenant 越权 ----------

    @Test
    void m3InternalCannotReadTenantBKnowledgeAndConversations(CapturedOutput output) throws Exception {
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 知识库：GET/PUT/publish/disable B 文章 → 全部 404
        assertNotFound(getKnowledgeArticle(admin, ARTICLE_B_ID), "getKnowledgeArticle(B)");
        assertNotFound(updateKnowledgeArticle(admin, ARTICLE_B_ID, "新标题", "新内容"), "updateKnowledgeArticle(B)");
        assertNotFound(publishKnowledgeArticle(admin, ARTICLE_B_ID), "publishKnowledgeArticle(B)");
        assertNotFound(disableKnowledgeArticle(admin, ARTICLE_B_ID), "disableKnowledgeArticle(B)");

        // 对话：GET/messages/takeover/release B 对话 → 全部 404
        assertNotFound(getConversation(admin, CONV_B_ID), "getConversation(B)");
        assertNotFound(createStaffMessage(admin, CONV_B_ID, "PHONE", "补录内容"), "createStaffMessage(B)");
        assertNotFound(takeoverConversation(admin, CONV_B_ID, "测试接管"), "takeoverConversation(B)");
        assertNotFound(releaseConversation(admin, CONV_B_ID), "releaseConversation(B)");

        // 账单：GET B bill → 404
        assertNotFound(getCustomerServiceBillSummary(admin, BILL_B_ID), "getCustomerServiceBillSummary(B)");

        // B 租户对象与不存在对象响应逐字段一致
        JsonNode bArticle = readJson(getKnowledgeArticle(admin, ARTICLE_B_ID));
        JsonNode missingArticle = readJson(getKnowledgeArticle(admin, UUID.randomUUID().toString()));
        assertEqualsFields(bArticle, missingArticle, "知识条目越权与不存在必须逐字段一致");

        JsonNode bConv = readJson(getConversation(admin, CONV_B_ID));
        JsonNode missingConv = readJson(getConversation(admin, UUID.randomUUID().toString()));
        assertEqualsFields(bConv, missingConv, "对话越权与不存在必须逐字段一致");

        JsonNode bBill = readJson(getCustomerServiceBillSummary(admin, BILL_B_ID));
        JsonNode missingBill = readJson(getCustomerServiceBillSummary(admin, UUID.randomUUID().toString()));
        assertEqualsFields(bBill, missingBill, "账单越权与不存在必须逐字段一致");

        // 对照：GET/PUT 本租户 A 文章 200
        assertEquals(200, getKnowledgeArticle(admin, ARTICLE_A_ID).getStatus(), "本租户知识条目可读");
        assertEquals(200, getConversation(admin, CONV_A_ID).getStatus(), "本租户对话可读");
        assertEquals(200, getCustomerServiceBillSummary(admin, BILL_A_ID).getStatus(), "本租户账单可读");

        // 日志断言
        assertTrue(output.getOut().contains("security_event"), "越权拒绝必须输出 security_event 日志");
        assertTrue(output.getOut().contains("result=DENIED"), "日志必须含 result=DENIED");
        assertTrue(output.getOut().contains("targetId=" + ARTICLE_B_ID), "日志 targetId 必须为请求传入的 B 知识条目 UUID");
        assertTrue(output.getOut().contains("action=getKnowledgeArticle"), "日志必须含 action");
    }

    // ---------- TEST-SEC-001 扩展：11.b 管理列表 items/total 双域隔离与角色矩阵 ----------

    @Test
    void knowledgeListScopedByTenantCommunityAndRoleMatrix() throws Exception {
        // 同 Tenant 第二 Community 夹具 + 跨域同词文章
        String community2Id = UUID.randomUUID().toString();
        String articleA2Id = UUID.randomUUID().toString();
        // uq_community_one_active_per_tenant：第二社区用非 ACTIVE 状态（隔离语义与 status 无关）
        seedJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, '第二社区', 'INACTIVE')",
                UUID.fromString(community2Id), UUID.fromString(SEED_TENANT_ID));
        seedPublishedArticle(articleA2Id, SEED_TENANT_ID, community2Id,
                "A2 知识条目", "隔离探针内容", ACCOUNT_A_ID, "page-security-a2");

        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 列表 total/items 只含本 Tenant 本 Community：不见 A2（跨社区）、不见 B（跨租户）
        JsonNode list = readJson(mockMvc.perform(get("/api/v1/knowledge/articles").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, list.get("total").asLong(), "列表 total 只统计本双域");
        assertEquals(ARTICLE_A_ID, list.get("items").get(0).get("id").asText());

        // keyword 同词跨域探针：内容含“知识条目”的 A/B/A2 三行，只有 A 命中
        JsonNode keyword = readJson(mockMvc.perform(get("/api/v1/knowledge/articles")
                        .param("keyword", "知识条目").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, keyword.get("total").asLong(), "跨域同词文章不得混入");
        assertEquals(ARTICLE_A_ID, keyword.get("items").get(0).get("id").asText());

        // 角色矩阵：001/002/003 可读列表；004/005 403；匿名 401
        seedInternalAccount("iso-list-agent", "ListAgent@2026", "ROLE-002");
        seedInternalAccount("iso-list-staff", "ListStaff@2026", "ROLE-003");
        seedInternalAccount("iso-list-repair", "ListRepair@2026", "ROLE-004");
        Auth agent = authenticate("iso-list-agent", "ListAgent@2026");
        Auth staff = authenticate("iso-list-staff", "ListStaff@2026");
        Auth repair = authenticate("iso-list-repair", "ListRepair@2026");
        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);

        assertEquals(200, mockMvc.perform(get("/api/v1/knowledge/articles").with(withXsrf(agent)))
                .andReturn().getResponse().getStatus(), "ROLE-002 列表可读");
        assertEquals(200, mockMvc.perform(get("/api/v1/knowledge/articles").with(withXsrf(staff)))
                .andReturn().getResponse().getStatus(), "ROLE-003 列表可读");
        assertEquals(403, mockMvc.perform(get("/api/v1/knowledge/articles").with(withXsrf(repair)))
                .andReturn().getResponse().getStatus(), "ROLE-004 列表 403");
        assertEquals(403, mockMvc.perform(get("/api/v1/knowledge/articles").with(withXsrf(owner)))
                .andReturn().getResponse().getStatus(), "ROLE-005 列表 403");
        assertEquals(401, mockMvc.perform(get("/api/v1/knowledge/articles"))
                .andReturn().getResponse().getStatus(), "匿名列表 401");
    }

    // ---------- TEST-SEC-002 扩展：M3 业主入口跨 Tenant 越权 ----------

    @Test
    void m3OwnerCannotProbeTenantBConversations(CapturedOutput output) throws Exception {
        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);

        // GET B 对话 → 404
        assertNotFound(getOwnerConversation(owner, CONV_B_ID), "getOwnerConversation(B)");

        // POST messages（B 对话）→ 404
        assertNotFound(createOwnerMessage(owner, CONV_B_ID, "业主消息"), "createOwnerMessage(B)");

        // POST create（body 带 B 租户 unitId）→ 404「房屋不存在或未绑定」
        MockHttpServletResponse createB = createOwnerConversationWithUnit(owner, UNIT_B_ID, "新对话");
        assertEquals(404, createB.getStatus(), "createOwnerConversation(B unitId) 必须 404");
        JsonNode createBBody = readJson(createB);
        assertEquals("NOT_FOUND", createBBody.get("code").asText());

        // 对照：GET 本人 A 对话 200
        assertEquals(200, getOwnerConversation(owner, CONV_A_ID).getStatus(), "本人对话可读");

        // 日志断言
        assertTrue(output.getOut().contains("security_event"), "业主越权拒绝必须输出 security_event 日志");
        assertTrue(output.getOut().contains("result=DENIED"), "日志必须含 result=DENIED");
    }

    @Test
    void m3OwnerCannotAccessOtherOwnersConversationInSameTenant(CapturedOutput output) throws Exception {
        Auth owner = authenticateOwner(OWNER_A_PHONE, OWNER_PASSWORD);

        // A 租户另一业主的对话 → GET 403（契约明确非本人 403）
        MockHttpServletResponse getOther = getOwnerConversation(owner, CONV_A2_ID);
        assertEquals(403, getOther.getStatus(), "非本人对话必须 403");
        JsonNode getOtherBody = readJson(getOther);
        assertEquals("FORBIDDEN", getOtherBody.get("code").asText());

        // POST messages（非本人对话）→ 404（findOwned 非本人 404）
        assertNotFound(createOwnerMessage(owner, CONV_A2_ID, "业主消息"), "createOwnerMessage(非本人)");

        // 日志断言
        assertTrue(output.getOut().contains("security_event"), "同租户非本人越权必须输出 security_event 日志");
        assertTrue(output.getOut().contains("result=DENIED"), "日志必须含 result=DENIED");
    }

    // ---------- M3 辅助方法 ----------

    private MockHttpServletResponse getKnowledgeArticle(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/knowledge/articles/" + id).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse updateKnowledgeArticle(Auth auth, String id, String title, String content) throws Exception {
        return mockMvc.perform(put("/api/v1/knowledge/articles/" + id).with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"content\":\"" + content + "\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse publishKnowledgeArticle(Auth auth, String id) throws Exception {
        return mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/publish").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse disableKnowledgeArticle(Auth auth, String id) throws Exception {
        return mockMvc.perform(post("/api/v1/knowledge/articles/" + id + "/disable").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse getConversation(Auth auth, String id) throws Exception {
        return mockMvc.perform(get("/api/v1/conversations/" + id).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse createStaffMessage(Auth auth, String conversationId, String channel, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/conversations/" + conversationId + "/messages").with(withXsrf(auth))
                        .header("Idempotency-Key", "sec-m3-msg:" + conversationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channel\":\"" + channel + "\",\"content\":\"" + content + "\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse takeoverConversation(Auth auth, String conversationId, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/conversations/" + conversationId + "/takeover").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + reason + "\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse releaseConversation(Auth auth, String conversationId) throws Exception {
        return mockMvc.perform(post("/api/v1/conversations/" + conversationId + "/release").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse getCustomerServiceBillSummary(Auth auth, String billId) throws Exception {
        return mockMvc.perform(get("/api/v1/customer-service/bills/" + billId).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse getOwnerConversation(Auth auth, String conversationId) throws Exception {
        return mockMvc.perform(get("/api/v1/owner/conversations/" + conversationId).with(withXsrf(auth)))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse createOwnerMessage(Auth auth, String conversationId, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/owner/conversations/" + conversationId + "/messages").with(withXsrf(auth))
                        .header("Idempotency-Key", "sec-m3-owner-msg:" + conversationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + content + "\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse createOwnerConversationWithUnit(Auth auth, String unitId, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/owner/conversations").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + unitId + "\",\"content\":\"" + content + "\"}"))
                .andReturn().getResponse();
    }

    // ---------- TEST-SEC-001~003 M4 扩展：Agent 工具端点跨 Tenant 负向 ----------

    @Autowired
    private ServiceAuthSigner serviceAuthSigner;

    private static final String AGENT_RUN_B_ID = "aaaaaaaa-bbbb-cccc-dddd-000000000001";

    @Test
    void m4ToolEndpoints_cannotAccessTenantBRun_viaServiceAuth(CapturedOutput output) throws Exception {
        // 创建 Tenant B 的 agent_run 记录（超级用户写入，RLS 不受限）
        seedJdbc.update(
                "INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,"
                        + " status, payload_version, payload, registration_key)"
                        + " VALUES (?, ?, ?, ?, 'CUSTOMER_SERVICE', 'QUEUED',"
                        + " 'agent-run-v1', '{\"conversationId\":\"" + CONV_B_ID + "\"}'::jsonb,"
                        + " 'security-test:" + AGENT_RUN_B_ID + "')",
                UUID.fromString(AGENT_RUN_B_ID),
                UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID),
                UUID.fromString(AGENT_RUN_B_ID));

        // 以 serviceAuth 签名调用 4 个工具端点，传入 Tenant B 的 agent_run_id
        // query-context：查询 Tenant A 的对话，应返回 404（RLS 过滤，Tenant B 上下文看不到 Tenant A 数据）
        assertToolNotFound("POST", "/internal/agent-tools/query-context",
                "{\"conversationId\":\"" + CONV_A_ID + "\"}", AGENT_RUN_B_ID,
                "query-context(Tenant A via Tenant B run)");

        // wiki-index：返回 200（RLS 过滤后只含 Tenant B 自己的目录，不泄露 Tenant A 知识页）
        MockHttpServletResponse ksResponse = performToolRequest("POST",
                "/internal/agent-tools/wiki-index",
                "{\"mode\":\"FLAT\"}", AGENT_RUN_B_ID);
        assertEquals(200, ksResponse.getStatus(), "wiki-index(Tenant B) 应返回 200");
        JsonNode wikiIndex = readJson(ksResponse);
        assertEquals(1, wikiIndex.path("totalPages").asInt(),
                "wiki-index(Tenant B) 只应看到本租户目录");
        for (JsonNode page : wikiIndex.path("pages")) {
            assertFalse(ARTICLE_A_ID.equals(page.path("pageId").asText()),
                    "wiki-index(Tenant B) 不得看到 Tenant A 的知识页");
        }

        // reply-message / create-work-item：参数校验或幂等键依赖更复杂，
        // 跨 Tenant 隔离已由 query-context 验证（Tenant 从 agent_run 可信记录建立）。
        // 详细工具管线门禁由 AgentToolGateIntegrationTest 覆盖。

        // 不存在的 agent_run_id 也返回 404（不泄露存在性）
        String fakeRunId = "00000000-0000-0000-0000-999999999999";
        assertToolNotFound("POST", "/internal/agent-tools/query-context",
                "{\"conversationId\":\"" + CONV_B_ID + "\"}", fakeRunId,
                "query-context(不存在 agent_run)");

        // serviceAuth 失败路径：无签名 → 401
        MvcResult noAuthResult = mockMvc.perform(
                post("/internal/agent-tools/query-context")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conversationId\":\"" + CONV_B_ID + "\"}"))
                .andReturn();
        assertEquals(401, noAuthResult.getResponse().getStatus(),
                "无签名调用工具端点必须返回 401");

        // 日志断言
        assertTrue(output.getOut().contains("service_auth_rejected") || output.getOut().contains("security_event"),
                "越权/认证拒绝必须输出安全日志");
    }

    private void assertToolNotFound(String method, String path, String body, String agentRunId,
                                     String label) throws Exception {
        MockHttpServletResponse response = performToolRequest(method, path, body, agentRunId);
        assertEquals(404, response.getStatus(), label + " 必须返回 404");
    }

    private MockHttpServletResponse performToolRequest(String method, String path, String body,
                                                        String agentRunId) throws Exception {
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign(method, path, bodyBytes);

        MockHttpServletRequestBuilder requestBuilder = method.equals("POST") ? post(path) : get(path);
        requestBuilder = requestBuilder
                .header("X-Agent-Run-Id", agentRunId)
                .header("X-Service-Id", headers.get("X-Service-Id"))
                .header("X-Timestamp", headers.get("X-Timestamp"))
                .header("X-Nonce", headers.get("X-Nonce"))
                .header("X-Body-Hash", headers.get("X-Body-Hash"))
                .header("Authorization", headers.get("Authorization"));
        if (body != null) {
            requestBuilder = requestBuilder
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body);
        }
        return mockMvc.perform(requestBuilder).andReturn().getResponse();
    }

    /** 已认证上下文：SESSION cookie + CSRF token。 */
    private record Auth(String sessionId, String xsrfToken) {
    }

    // ==================== M5 安全隔离矩阵 ====================

    private static final String WORK_ORDER_A_ID = "22222222-3333-4444-5555-666666666666";
    private static final String WORK_ORDER_B_ID = "22222222-3333-4444-5555-777777777777";
    private static final String AGENT_RUN_A_WO = "22222222-4444-5555-6666-777777777777";
    private static final String AGENT_RUN_B_WO = "22222222-4444-5555-6666-888888888888";

    private void seedM5WorkOrders() {
        // Tenant A work order（UNIT_A_ID 已在 seedFixture 中创建）
        seedJdbc.update(
                "INSERT INTO work_order (id, tenant_id, community_id, unit_id, no, category, description,"
                        + " contact_phone, status, risk_level, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'WO-M5-A-001', '维修', 'A 租户工单', '13800000001',"
                        + " 'PENDING_ASSIGNMENT', 'NORMAL', 0, NOW(), NOW())"
                        + " ON CONFLICT (id) DO NOTHING",
                UUID.fromString(WORK_ORDER_A_ID), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(UNIT_A_ID));
        // Tenant B property_unit（确保 FK 存在）
        seedJdbc.update(
                "INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area, version)"
                        + " VALUES (?, ?, ?, ?, 'B-101', 80.00, 0)"
                        + " ON CONFLICT (id) DO NOTHING",
                UUID.fromString(UNIT_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(BUILDING_B_ID));
        // Tenant B work order
        seedJdbc.update(
                "INSERT INTO work_order (id, tenant_id, community_id, unit_id, no, category, description,"
                        + " contact_phone, status, risk_level, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, 'WO-M5-B-001', '维修', 'B 租户工单', '13800000020',"
                        + " 'PENDING_ASSIGNMENT', 'NORMAL', 0, NOW(), NOW())"
                        + " ON CONFLICT (id) DO NOTHING",
                UUID.fromString(WORK_ORDER_B_ID), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(UNIT_B_ID));
        // Tenant A WORK_ORDER agent run
        seedJdbc.update(
                "INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,"
                        + " status, payload_version, payload, registration_key)"
                        + " VALUES (?, ?, ?, ?, 'WORK_ORDER', 'QUEUED', 'v1', '{}'::jsonb, ?)"
                        + " ON CONFLICT (agent_run_id) DO NOTHING",
                UUID.fromString(AGENT_RUN_A_WO), UUID.fromString(SEED_TENANT_ID),
                UUID.fromString(SEED_COMMUNITY_ID), UUID.fromString(AGENT_RUN_A_WO),
                "m5-sec-a:" + AGENT_RUN_A_WO);
        // Tenant B WORK_ORDER agent run
        seedJdbc.update(
                "INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,"
                        + " status, payload_version, payload, registration_key)"
                        + " VALUES (?, ?, ?, ?, 'WORK_ORDER', 'QUEUED', 'v1', '{}'::jsonb, ?)"
                        + " ON CONFLICT (agent_run_id) DO NOTHING",
                UUID.fromString(AGENT_RUN_B_WO), UUID.fromString(TENANT_B_ID),
                UUID.fromString(COMMUNITY_B_ID), UUID.fromString(AGENT_RUN_B_WO),
                "m5-sec-b:" + AGENT_RUN_B_WO);
    }

    @Test
    void m5_queryWorkOrderContext_crossTenant_returns404(CapturedOutput output) throws Exception {
        seedM5WorkOrders();
        // Tenant A agent run 查询 Tenant B 工单 → 404
        String body = "{\"workOrderId\":\"" + WORK_ORDER_B_ID + "\"}";
        MockHttpServletResponse response = performToolRequest("POST",
                "/internal/agent-tools/query-work-order-context", body, AGENT_RUN_A_WO);
        assertEquals(404, response.getStatus(),
                "Tenant A Agent 查询 Tenant B 工单必须 404 NOT_FOUND");
        // Tenant B agent run 查询 Tenant A 工单 → 404
        String bodyA = "{\"workOrderId\":\"" + WORK_ORDER_A_ID + "\"}";
        MockHttpServletResponse responseB = performToolRequest("POST",
                "/internal/agent-tools/query-work-order-context", bodyA, AGENT_RUN_B_WO);
        assertEquals(404, responseB.getStatus(),
                "Tenant B Agent 查询 Tenant A 工单必须 404 NOT_FOUND");
        // 存在性不泄露：不存在的工单 vs 跨租户工单响应一致
        JsonNode crossTenant = readJson(response);
        String missingBody = "{\"workOrderId\":\"" + UUID.randomUUID() + "\"}";
        MockHttpServletResponse missing = performToolRequest("POST",
                "/internal/agent-tools/query-work-order-context", missingBody, AGENT_RUN_A_WO);
        JsonNode missingJson = readJson(missing);
        assertEqualsFields(crossTenant, missingJson, "跨租户与不存在必须逐字段一致");
    }

    @Test
    void m5_classifyWorkOrder_crossTenant_returns404() throws Exception {
        seedM5WorkOrders();
        String body = "{\"workOrderId\":\"" + WORK_ORDER_B_ID + "\",\"category\":\"维修\","
                + "\"riskLevel\":\"NORMAL\",\"confidence\":0.9,\"targetVersion\":0}";
        MockHttpServletResponse response = performToolRequest("POST",
                "/internal/agent-tools/classify-work-order", body, AGENT_RUN_A_WO);
        assertTrue(response.getStatus() >= 400,
                "Tenant A Agent 分类 Tenant B 工单必须被拒绝: " + response.getStatus());
        // 验证不是200成功
        assertTrue(response.getStatus() != 200,
                "跨租户分类不得成功");
    }

    @Test
    void m5_autoAssign_crossTenant_returns404() throws Exception {
        seedM5WorkOrders();
        String body = "{\"workOrderId\":\"" + WORK_ORDER_B_ID + "\",\"repairerId\":\""
                + UUID.randomUUID() + "\",\"reason\":\"跨租户\",\"targetVersion\":0}";
        MockHttpServletResponse response = performToolRequest("POST",
                "/internal/agent-tools/auto-assign-work-order", body, AGENT_RUN_A_WO);
        assertTrue(response.getStatus() >= 400,
                "跨租户自动派单必须被拒绝: " + response.getStatus());
    }

    @Test
    void m5_requestApproval_crossTenant_returns404() throws Exception {
        seedM5WorkOrders();
        String body = "{\"actionType\":\"WORK_ORDER_ASSIGNMENT\",\"targetType\":\"workOrder\","
                + "\"targetId\":\"" + WORK_ORDER_B_ID + "\",\"reason\":\"跨租户审批\","
                + "\"targetVersion\":\"0\"}";
        MockHttpServletResponse response = performToolRequest("POST",
                "/internal/agent-tools/request-approval", body, AGENT_RUN_A_WO);
        assertTrue(response.getStatus() >= 400,
                "Tenant A Agent 为 Tenant B 工单创建审批必须被拒绝: " + response.getStatus());
    }

    @Test
    void m5_workOrderDetail_rls_enforced() throws Exception {
        seedM5WorkOrders();
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        // Tenant A 管理员查看 Tenant A 工单 → 200
        MockHttpServletResponse ok = mockMvc.perform(
                get("/api/v1/work-orders/" + WORK_ORDER_A_ID).with(withXsrf(admin)))
                .andReturn().getResponse();
        assertEquals(200, ok.getStatus(), "本租户工单详情必须 200");
        // Tenant A 管理员查看 Tenant B 工单 → 404（RLS 过滤）
        assertNotFound(
                mockMvc.perform(get("/api/v1/work-orders/" + WORK_ORDER_B_ID).with(withXsrf(admin)))
                        .andReturn().getResponse(),
                "跨租户工单详情必须 404");
    }

    @Test
    void m5_workOrderList_rls_filtered() throws Exception {
        seedM5WorkOrders();
        Auth admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
        // 列表不应包含 Tenant B 工单
        MockHttpServletResponse listResponse = mockMvc.perform(
                get("/api/v1/work-orders").with(withXsrf(admin)).param("limit", "100"))
                .andReturn().getResponse();
        assertEquals(200, listResponse.getStatus());
        JsonNode page = readJson(listResponse);
        String listBody = page.toString();
        assertTrue(!listBody.contains(WORK_ORDER_B_ID),
                "工单列表不得包含 Tenant B 工单");
    }
}
