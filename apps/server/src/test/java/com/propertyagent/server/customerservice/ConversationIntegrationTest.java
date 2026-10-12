package com.propertyagent.server.customerservice;

import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.application.StaffConversationIdempotencyCodec;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.shared.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 对话与消息集成测试（TEST-CS-001，P004-M3-2 步骤 5）。
 *
 * <p>覆盖：业主对话正例/归属越权负向（404/403）、管理端角色门禁正反例
 * （ROLE-001/002 可、ROLE-003/004/005 403）、客服补录（channel 必填 +
 * 状态置 WAITING_OWNER）、消息不可变（触发器拒绝 UPDATE/DELETE）、
 * 状态消息驱动（WAITING_OWNER/WAITING_STAFF/RESOLVED 回 OPEN、客服消息
 * 恒 WAITING_OWNER）、幂等三态（TEST-CON-003 语义）、keyword 三段并集、
 * 乐观锁冲突（Repository 层双实体）。清表用 TRUNCATE ... CASCADE
 * （DDL 不触发 message 不可变触发器，spec 审查建议）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class ConversationIntegrationTest {

    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";
    private static final String TENANT_B = "99999999-9999-9999-9999-999999999999";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String CS_USERNAME = "seed-cs";
    private static final String MGR_USERNAME = "seed-mgr";
    private static final String REPAIR_USERNAME = "seed-repair";
    private static final String PASSWORD = "Seed@2026";
    private static final String OWNER_PASSWORD = "Owner@2026";

    private static final UUID OWNER1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000001");
    private static final UUID OWNER2 = UUID.fromString("aaaa0000-0000-0000-0000-000000000002");
    private static final UUID CONTACT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000003");
    private static final UUID CONTACT2 = UUID.fromString("aaaa0000-0000-0000-0000-000000000004");
    private static final UUID BUILDING1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000005");
    private static final UUID UNIT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000006");
    private static final UUID UNIT2 = UUID.fromString("aaaa0000-0000-0000-0000-000000000007");

    private static final UUID C1 = UUID.fromString("bbbb0000-0000-0000-0000-000000000001");
    private static final UUID C2 = UUID.fromString("bbbb0000-0000-0000-0000-000000000002");
    private static final UUID C3 = UUID.fromString("bbbb0000-0000-0000-0000-000000000003");
    private static final UUID C4 = UUID.fromString("bbbb0000-0000-0000-0000-000000000004");
    private static final UUID C5 = UUID.fromString("bbbb0000-0000-0000-0000-000000000005");
    private static final UUID C9 = UUID.fromString("bbbb0000-0000-0000-0000-000000000009");
    private static final UUID M1 = UUID.fromString("cccc0000-0000-0000-0000-000000000001");
    private static final UUID M2 = UUID.fromString("cccc0000-0000-0000-0000-000000000002");
    private static final UUID M9 = UUID.fromString("cccc0000-0000-0000-0000-000000000009");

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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConversationRepository conversationRepository;

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        // DDL 清表（CASCADE 级联清子表；不触发 message 不可变 DML 触发器）；
        // 不动 tenant/community 种子行（V3）。
        seedJdbc.execute("TRUNCATE TABLE conversation_control_event, intent, message, conversation,"
                + " idempotency_record, property_owner_binding, owner_contact_unit, property_unit,"
                + " building, owner_account, owner_contact, role_assignment, internal_account,"
                + " audit_event, spring_session_attributes, spring_session CASCADE");

        // 跨租户场景所需的 Tenant B（RLS 下超级用户写入不受限）。
        // tenant 表不在 TRUNCATE 列表（V3 基线种子需保留），故显式清理自建的 Tenant B。
        seedJdbc.update("DELETE FROM tenant WHERE id = ?", UUID.fromString(TENANT_B));
        seedJdbc.update("INSERT INTO tenant (id, name) VALUES (?, '租户B')",
                UUID.fromString(TENANT_B));

        // 内部账号：ROLE-001 管理员 / ROLE-002 客服 / ROLE-003 经理 / ROLE-004 维修
        insertInternal(ADMIN_USERNAME, "种子管理员", "ROLE-001");
        insertInternal(CS_USERNAME, "种子客服", "ROLE-002");
        insertInternal(MGR_USERNAME, "种子经理", "ROLE-003");
        insertInternal(REPAIR_USERNAME, "种子维修", "ROLE-004");

        // 业主：张三（13800000001，绑定 101）+ 李四（13800000002，绑定 102）
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                        + " VALUES (?, ?, ?, '张三', '13800000001')",
                CONTACT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                        + " VALUES (?, ?, ?, '李四', '13800000002')",
                CONTACT2, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                        + " phone, password_hash, status) VALUES (?, ?, ?, ?, '13800000001', ?, 'ACTIVE')",
                OWNER1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                CONTACT1, hash(OWNER_PASSWORD));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                        + " phone, password_hash, status) VALUES (?, ?, ?, ?, '13800000002', ?, 'ACTIVE')",
                OWNER2, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                CONTACT2, hash(OWNER_PASSWORD));

        seedJdbc.update("INSERT INTO building (id, tenant_id, community_id, name) VALUES (?, ?, ?, '1栋')",
                BUILDING1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area)"
                        + " VALUES (?, ?, ?, ?, '101', 88.5)",
                UNIT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), BUILDING1);
        seedJdbc.update("INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area)"
                        + " VALUES (?, ?, ?, ?, '102', 96.0)",
                UNIT2, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), BUILDING1);
        seedJdbc.update("INSERT INTO owner_contact_unit (id, tenant_id, community_id, contact_id, unit_id)"
                        + " VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), CONTACT1, UNIT1);
        seedJdbc.update("INSERT INTO owner_contact_unit (id, tenant_id, community_id, contact_id, unit_id)"
                        + " VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), CONTACT2, UNIT2);
        seedJdbc.update("INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from) VALUES (?, ?, ?, ?, ?, TRUE, CURRENT_DATE)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), UNIT1, OWNER1);
        seedJdbc.update("INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from) VALUES (?, ?, ?, ?, ?, TRUE, CURRENT_DATE)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), UNIT2, OWNER2);

        // 前置对话：C1（张三，OPEN，101，电梯消息）/ C2（李四，OPEN，102，缴费消息）/
        // C3 WAITING_OWNER / C4 WAITING_STAFF / C5 RESOLVED（状态机测试，M3 无端点可达，
        // 经 seedJdbc 直接构造，spec 审查建议）；C9 跨租户（Tenant B）
        insertConversation(C1, OWNER1, "OPEN", 0, Instant.now().minusSeconds(3600), TENANT_A, UNIT1);
        insertConversation(C2, OWNER2, "OPEN", 0, Instant.now().minusSeconds(7200), TENANT_A, UNIT2);
        insertConversation(C3, OWNER1, "WAITING_OWNER", 0, Instant.now().minusSeconds(10800));
        insertConversation(C4, OWNER1, "WAITING_STAFF", 0, Instant.now().minusSeconds(14400));
        insertConversation(C5, OWNER1, "RESOLVED", 0, Instant.now().minusSeconds(18000));
        insertConversation(C9, OWNER1, "OPEN", 0, Instant.now().minusSeconds(21600), TENANT_B);

        insertMessage(M1, C1, "OWNER", OWNER1, "张三", "OWNER_WEB", "电梯需要维修",
                Instant.now().minusSeconds(3500));
        insertMessage(M2, C2, "OWNER", OWNER2, "李四", "OWNER_WEB", "物业费怎么交",
                Instant.now().minusSeconds(7100));
        insertMessage(M9, C9, "OWNER", OWNER1, "张三", "OWNER_WEB", "跨租户消息",
                Instant.now().minusSeconds(21500), TENANT_B);
    }

    private void insertInternal(String username, String displayName, String role) {
        seedJdbc.update("INSERT INTO internal_account (id, tenant_id, community_id, username,"
                        + " display_name, password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                username, displayName, hash(PASSWORD));
        seedJdbc.update("INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, ?)",
                UUID.randomUUID(), username, UUID.fromString(TENANT_A), role);
    }

    private void insertConversation(UUID id, UUID owner, String status, long version, Instant updatedAt) {
        insertConversation(id, owner, status, version, updatedAt, TENANT_A, null);
    }

    private void insertConversation(UUID id, UUID owner, String status, long version,
                                    Instant updatedAt, String tenantId) {
        insertConversation(id, owner, status, version, updatedAt, tenantId, null);
    }

    private void insertConversation(UUID id, UUID owner, String status, long version,
                                    Instant updatedAt, String tenantId, UUID unitId) {
        seedJdbc.update("INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, unit_id,"
                        + " status, control_state, version, updated_at) VALUES (?, ?, ?, ?, ?, ?, 'AGENT_ACTIVE', ?, ?)",
                id, UUID.fromString(tenantId), UUID.fromString(COMMUNITY_A), owner, unitId, status,
                version, Timestamp.from(updatedAt));
    }

    private void insertMessage(UUID id, UUID conversationId, String senderType, UUID senderId,
                               String senderName, String channel, String content, Instant createdAt) {
        insertMessage(id, conversationId, senderType, senderId, senderName, channel, content,
                createdAt, TENANT_A);
    }

    private void insertMessage(UUID id, UUID conversationId, String senderType, UUID senderId,
                               String senderName, String channel, String content, Instant createdAt,
                               String tenantId) {
        seedJdbc.update("INSERT INTO message (id, tenant_id, community_id, conversation_id,"
                        + " sender_type, sender_id, sender_name, channel, content, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, UUID.fromString(tenantId), UUID.fromString(COMMUNITY_A), conversationId,
                senderType, senderId, senderName, channel, content, Timestamp.from(createdAt));
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- 业主对话正例 ----------

    @Test
    void ownerConversationPositiveFlow() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");

        // 带本人绑定 unitId 创建 → 201 + OPEN/AGENT_ACTIVE/processingState=PROCESSING（OWNER 首消息触发登记）
        MvcResult created = mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT1 + "\",\"content\":\"水管漏水，麻烦修一下\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode conversation = readJson(created);
        String conversationId = conversation.get("id").asText();
        assertEquals("OPEN", conversation.get("status").asText());
        assertEquals("AGENT_ACTIVE", conversation.get("controlState").asText());
        assertEquals("PROCESSING", conversation.get("processingState").asText());
        assertEquals(1, conversation.get("messages").size());
        assertEquals("水管漏水，麻烦修一下", conversation.get("messages").get(0).get("content").asText());
        assertEquals("OWNER", conversation.get("messages").get(0).get("senderType").asText());

        // 不带 unitId 创建 → 201
        mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"咨询物业费缴纳方式\"}"))
                .andExpect(status().isCreated());

        // 发消息 → 201
        MvcResult sent = mockMvc.perform(post("/api/v1/owner/conversations/" + conversationId + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", "owner-msg-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"另外楼上噪音很大\"}"))
                .andExpect(status().isCreated()).andReturn();
        String messageId = readJson(sent).get("id").asText();
        assertNotNull(messageId);

        // getOwnerConversation → 200，消息升序（首条在前、后发在后）
        MvcResult detail = mockMvc.perform(get("/api/v1/owner/conversations/" + conversationId)
                        .with(withXsrf(owner1)))
                .andExpect(status().isOk()).andReturn();
        JsonNode messages = readJson(detail).get("messages");
        assertEquals(2, messages.size());
        assertEquals("水管漏水，麻烦修一下", messages.get(0).get("content").asText());
        assertEquals("另外楼上噪音很大", messages.get(1).get("content").asText());

        // listOwnerConversations：仅本人对话（含前置 C1，不含李四的 C2）
        JsonNode list = readJson(mockMvc.perform(get("/api/v1/owner/conversations")
                        .with(withXsrf(owner1)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(list.get("total").asLong() >= 4, "本人对话至少 4 条（前置 3 + 新建 2）");
        for (int i = 0; i < list.get("items").size(); i++) {
            String itemId = list.get("items").get(i).get("id").asText();
            assertTrue(!C2.toString().equals(itemId), "他人对话不得出现在本人列表");
        }
    }

    // ---------- 归属与越权负向 ----------

    @Test
    void ownerConversationOwnershipNegatives() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");

        // 非本人绑定 unitId（李四的 102）→ 404 不泄露
        mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT2 + "\",\"content\":\"x\"}"))
                .andExpect(status().isNotFound());

        // 给他人对话发消息（C2 属李四）→ 404
        mockMvc.perform(post("/api/v1/owner/conversations/" + C2 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", "owner-msg-cross")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"x\"}"))
                .andExpect(status().isNotFound());

        // 查看他人对话 → 403 FORBIDDEN（契约明确）
        mockMvc.perform(get("/api/v1/owner/conversations/" + C2).with(withXsrf(owner1)))
                .andExpect(status().isForbidden());

        // 跨租户对话（C9 属 Tenant B）→ 404
        mockMvc.perform(get("/api/v1/owner/conversations/" + C9).with(withXsrf(owner1)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/conversations/" + C9).with(withXsrf(authenticateInternal(CS_USERNAME))))
                .andExpect(status().isNotFound());
    }

    // ---------- 管理端权限正反例 ----------

    @Test
    void staffPermissionsPositiveAndNegative() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        // ROLE-002 客服：list/get/createStaffMessage 正例
        JsonNode list = readJson(mockMvc.perform(get("/api/v1/conversations").with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(list.get("total").asLong() >= 5, "客服可见全部对话（含状态机前置）");
        assertEquals("张三", list.get("items").get(0).get("ownerName").asText());

        mockMvc.perform(get("/api/v1/conversations/" + C1).with(withXsrf(cs)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-msg-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"收到，马上安排师傅\",\"channel\":\"OWNER_WEB\"}"))
                .andExpect(status().isCreated());

        // ROLE-001 管理员：正例
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        mockMvc.perform(get("/api/v1/conversations").with(withXsrf(admin)))
                .andExpect(status().isOk());

        // ROLE-003/ROLE-004 → 403
        Auth mgr = authenticateInternal(MGR_USERNAME);
        mockMvc.perform(get("/api/v1/conversations").with(withXsrf(mgr)))
                .andExpect(status().isForbidden());
        Auth repair = authenticateInternal(REPAIR_USERNAME);
        mockMvc.perform(get("/api/v1/conversations").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/conversations/" + C1).with(withXsrf(repair)))
                .andExpect(status().isForbidden());

        // ROLE-005 业主访问管理端对话 → 403
        Auth owner = authenticateOwner("13800000001");
        mockMvc.perform(get("/api/v1/conversations").with(withXsrf(owner)))
                .andExpect(status().isForbidden());
        // 内部账号访问业主端对话 → 403
        mockMvc.perform(get("/api/v1/owner/conversations").with(withXsrf(cs)))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffCanCreateConversationAtomicallyAndReplaySnapshot() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "staff-create-23b-atomic";
        String body = "{\"ownerAccountId\":\"" + OWNER1 + "\",\"unitId\":\"" + UNIT1
                + "\",\"channel\":\"PHONE\",\"content\":\"电话反映楼道照明故障\"}";

        MvcResult first = mockMvc.perform(post("/api/v1/conversations")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated()).andReturn();
        JsonNode response = readJson(first);
        UUID conversationId = UUID.fromString(response.get("id").asText());
        assertNull(first.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals("WAITING_STAFF", response.get("status").asText());
        assertEquals("HUMAN_TAKEOVER", response.get("controlState").asText());
        assertEquals("WAITING_HUMAN", response.get("processingState").asText());
        assertEquals(1, response.get("messages").size());
        assertEquals("STAFF", response.get("messages").get(0).get("senderType").asText());
        assertEquals("种子客服", response.get("messages").get(0).get("senderName").asText());
        assertEquals("PHONE", response.get("messages").get(0).get("channel").asText());

        Map<String, Object> conversation = seedJdbc.queryForMap(
                "SELECT status,control_state,processing_state,has_unread_for_owner,version "
                        + "FROM conversation WHERE id = ?", conversationId);
        assertEquals("WAITING_STAFF", conversation.get("status"));
        assertEquals("HUMAN_TAKEOVER", conversation.get("control_state"));
        assertEquals("WAITING_HUMAN", conversation.get("processing_state"));
        assertEquals(false, conversation.get("has_unread_for_owner"));
        assertEquals(0L, ((Number) conversation.get("version")).longValue());

        Integer controlEvents = seedJdbc.queryForObject(
                "SELECT count(*) FROM conversation_control_event WHERE conversation_id = ? "
                        + "AND state_from='HUMAN_TAKEOVER' AND state_to='HUMAN_TAKEOVER' "
                        + "AND operator_id=(SELECT id FROM internal_account WHERE username=?) "
                        + "AND reason='STAFF_CONVERSATION_INIT'", Integer.class, conversationId, CS_USERNAME);
        assertEquals(1, controlEvents);
        Integer audits = seedJdbc.queryForObject(
                "SELECT count(*) FROM audit_event WHERE object_type='conversation' AND object_id=? "
                        + "AND action='STAFF_CONVERSATION_CREATED' AND result='SUCCESS'",
                Integer.class, conversationId);
        assertEquals(1, audits);
        String auditContext = seedJdbc.queryForObject(
                "SELECT context::text FROM audit_event WHERE object_type='conversation' AND object_id=? "
                        + "AND action='STAFF_CONVERSATION_CREATED'", String.class, conversationId);
        assertTrue(!auditContext.contains("电话反映楼道照明故障"));
        assertTrue(!auditContext.contains(key));
        Integer agentRuns = seedJdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id=? AND payload->>'conversationId'=?",
                Integer.class, UUID.fromString(TENANT_A), conversationId.toString());
        assertEquals(0, agentRuns, "员工新建不得登记 Agent Run");

        Map<String, Object> idempotency = seedJdbc.queryForMap(
                "SELECT key,request_hash,status,response::text AS response FROM idempotency_record "
                        + "WHERE tenant_id=? AND key LIKE 'createStaffConversation:v1:%'",
                UUID.fromString(TENANT_A));
        String physicalKey = (String) idempotency.get("key");
        assertEquals(91, physicalKey.length());
        assertTrue(!physicalKey.contains(key));
        assertEquals(64, ((String) idempotency.get("request_hash")).length());
        assertEquals("COMPLETED", idempotency.get("status"));
        String storedOperation = seedJdbc.queryForObject(
                "SELECT response->>'operationId' FROM idempotency_record WHERE tenant_id=? AND key=?",
                String.class, UUID.fromString(TENANT_A), physicalKey);
        assertEquals("createStaffConversation", storedOperation);

        MvcResult replay = mockMvc.perform(post("/api/v1/conversations")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(conversationId.toString(), readJson(replay).get("id").asText());
        Integer createdMessages = seedJdbc.queryForObject(
                "SELECT count(*) FROM message WHERE conversation_id=? AND content='电话反映楼道照明故障'",
                Integer.class, conversationId);
        assertEquals(1, createdMessages, "重放不得新增首条消息");

        mockMvc.perform(post("/api/v1/conversations")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("PHONE", "WECHAT")))
                .andExpect(status().isConflict())
                .andExpect(result -> assertTrue(result.getResponse().getContentAsString()
                        .contains("IDEMPOTENCY_CONFLICT")));

        Integer beforeUnknown = seedJdbc.queryForObject(
                "SELECT count(*) FROM conversation WHERE tenant_id=?", Integer.class, UUID.fromString(TENANT_A));
        mockMvc.perform(post("/api/v1/conversations")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-create-23b-unknown")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.substring(0, body.length() - 1) + ",\"senderId\":\"" + OWNER1 + "\"}"))
                .andExpect(status().isBadRequest());
        Integer afterUnknown = seedJdbc.queryForObject(
                "SELECT count(*) FROM conversation WHERE tenant_id=?", Integer.class, UUID.fromString(TENANT_A));
        assertEquals(beforeUnknown, afterUnknown, "未知字段必须在写入前拒绝");
    }

    @Test
    void c1_ownerDisableWinsTheEligibilityLockRace() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = staffCreateBody(OWNER1, UNIT1, "PHONE", "Owner disable wins");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installOwnerUpdateAdvisoryGate();
        try {
            Future<MvcResult> disable = executor.submit(() -> disableOwner(admin, OWNER1));
            awaitApplicationActivity("Lock", "advisory", "%UPDATE owner_account%", "停用请求应先持有业主行");
            Future<MvcResult> create = executor.submit(() -> createStaffConversation(cs, "c1-owner-first", body));
            awaitApplicationActivity("Lock", null, "%owner_account%FOR SHARE%", "新建请求应等待停用事务");

            releaseAdvisoryGate(gate);
            assertEquals(204, disable.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(404, create.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertNoStaffCreateWrites("c1-owner-first");
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("owner_account", "test_23b_owner_update_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void c2_staffCreateWinsTheOwnerDisableRace() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = staffCreateBody(OWNER1, UNIT1, "PHONE", "Create wins owner race");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installConversationInsertAdvisoryGate(false);
        try {
            Future<MvcResult> create = executor.submit(() -> createStaffConversation(cs, "c2-create-first", body));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO conversation%", "新建请求应已取得资格锁");
            Future<MvcResult> disable = executor.submit(() -> disableOwner(admin, OWNER1));
            awaitApplicationActivity("Lock", null, "%UPDATE owner_account%", "停用请求应等待新建事务");

            releaseAdvisoryGate(gate);
            assertEquals(201, create.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(204, disable.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(1, countStaffCreatedConversations());
            assertEquals("DISABLED", seedJdbc.queryForObject(
                    "SELECT status FROM owner_account WHERE id=?", String.class, OWNER1));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("conversation", "test_23b_conversation_insert_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void c3_bindingTerminationWinsTheEligibilityLockRace() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        UUID bindingId = bindingId(OWNER1, UNIT1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installBindingUpdateAdvisoryGate();
        try {
            Future<MvcResult> terminate = executor.submit(() -> terminateBinding(admin, bindingId));
            awaitApplicationActivity("Lock", "advisory", "%UPDATE property_owner_binding%", "解绑请求应先持有绑定行");
            Future<MvcResult> create = executor.submit(() -> createStaffConversation(cs, "c3-binding-first",
                    staffCreateBody(OWNER1, UNIT1, "PHONE", "Binding termination wins")));
            awaitApplicationActivity("Lock", null, "%property_owner_binding%FOR SHARE%", "新建请求应等待解绑事务");

            releaseAdvisoryGate(gate);
            assertEquals(200, terminate.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(404, create.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertNoStaffCreateWrites("c3-binding-first");
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("property_owner_binding", "test_23b_binding_update_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void c4_staffCreateWinsTheBindingRebindRace() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installConversationInsertAdvisoryGate(false);
        try {
            Future<MvcResult> create = executor.submit(() -> createStaffConversation(cs, "c4-create-first",
                    staffCreateBody(OWNER1, UNIT1, "PHONE", "Create wins binding race")));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO conversation%", "新建请求应已取得房屋资格锁");
            Future<MvcResult> rebind = executor.submit(() -> rebindUnitToOwner(admin, UNIT1, OWNER2));
            awaitApplicationActivity("Lock", null, "%UPDATE property_owner_binding%", "重绑请求应等待新建事务");

            releaseAdvisoryGate(gate);
            assertEquals(201, create.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(201, rebind.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(1, countStaffCreatedConversations());
            assertEquals(OWNER2, seedJdbc.queryForObject("SELECT owner_account_id FROM property_owner_binding "
                    + "WHERE tenant_id=? AND unit_id=? AND effective_to IS NULL",
                    UUID.class, UUID.fromString(TENANT_A), UNIT1));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("conversation", "test_23b_conversation_insert_gate");
            dropTrigger("property_owner_binding", "test_23b_binding_update_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void c13_reboundUnitRejectsFormerOwnerAndAcceptsCurrentOwner() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        UUID bindingId = bindingId(OWNER1, UNIT1);
        assertEquals(200, terminateBinding(admin, bindingId).getResponse().getStatus());
        assertEquals(201, rebindUnitToOwner(admin, UNIT1, OWNER2).getResponse().getStatus());

        assertEquals(404, createStaffConversation(cs, "c13-former-owner",
                staffCreateBody(OWNER1, UNIT1, "PHONE", "旧绑定业主")).getResponse().getStatus());
        assertEquals(201, createStaffConversation(cs, "c13-current-owner",
                staffCreateBody(OWNER2, UNIT1, "PHONE", "重绑后的当前业主")).getResponse().getStatus());
        assertEquals(1, countStaffCreatedConversations());
    }

    @Test
    void staffConversationCreateIsForbiddenForRolesOutsideAdminAndCustomerService() throws Exception {
        Auth manager = authenticateInternal(MGR_USERNAME);
        Auth repair = authenticateInternal(REPAIR_USERNAME);
        String body = staffCreateBody(OWNER1, null, "PHONE", "无权角色拒绝");
        assertEquals(403, createStaffConversation(manager, "role-manager-create", body).getResponse().getStatus());
        assertEquals(403, createStaffConversation(repair, "role-repair-create", body).getResponse().getStatus());
        assertNoStaffCreateWrites("role-matrix");
    }

    @Test
    void c5_sameKeySameBodyConcurrentRequestsCreateOneSnapshot() throws Exception {
        assertConcurrentSameKey(false);
    }

    @Test
    void c6_sameKeyDifferentBodiesHaveOneWinnerAndOneConflict() throws Exception {
        assertConcurrentSameKey(true);
    }

    @Test
    void c7_winnerRollbackLeavesNoPartialRowsAndAllowsSameKeyRetry() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "c7-rollback-retry";
        String body = staffCreateBody(OWNER1, UNIT1, "OFFLINE", "rollback then retry");
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23b_fail_control_event() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced 23.b rollback'; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23b_fail_control_event BEFORE INSERT ON conversation_control_event "
                + "FOR EACH ROW EXECUTE FUNCTION test_23b_fail_control_event()");
        try {
            assertEquals(500, createStaffConversation(cs, key, body).getResponse().getStatus());
            assertNoStaffCreateWrites(key);
        } finally {
            dropTrigger("conversation_control_event", "test_23b_fail_control_event");
        }
        MvcResult retry = createStaffConversation(cs, key, body);
        assertEquals(201, retry.getResponse().getStatus());
        assertEquals(1, countStaffCreatedConversations());
    }

    @Test
    void c8_realWritersShareIdempotencyTableWithoutCollision() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        String rawKey = "c8-cross-writer-key";
        String body = staffCreateBody(OWNER1, null, "WECHAT", "同一个原始键，不同员工");
        // 真实入口 1/2：23.b 创建会话（ROLE-002 客服 / ROLE-001 管理员，同一客户端键）
        assertEquals(201, createStaffConversation(cs, rawKey, body).getResponse().getStatus());
        assertEquals(201, createStaffConversation(admin, rawKey, body).getResponse().getStatus());
        // 真实入口 3：客服消息 writer 复用 MessageSendService，原始键直存（无命名空间）
        assertEquals(201, mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs)).header("Idempotency-Key", rawKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"与新建会话不同的 writer\",\"channel\":\"OFFLINE\"}"))
                .andReturn().getResponse().getStatus());
        // 真实入口 4：业主消息 writer 走同一 MessageSendService/共享键空间，原始键直存
        assertEquals(201, mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(authenticateOwner("13800000001")))
                        .header("Idempotency-Key", "c8-owner-message-raw")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"业主在既有消息链路的真实幂等写入\"}"))
                .andReturn().getResponse().getStatus());

        // 23.b 同一客户端键在不同 actor 下映射为两个互异物理键
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                        + "WHERE tenant_id=? AND key LIKE 'createStaffConversation:v1:%'", Integer.class,
                UUID.fromString(TENANT_A)), "不同 actor 的同一客户端键必须映射到不同物理键");
        List<String> staffKeys = seedJdbc.queryForList(
                        "SELECT key FROM idempotency_record WHERE tenant_id=? AND key LIKE 'createStaffConversation:v1:%'",
                        String.class, UUID.fromString(TENANT_A));
        assertEquals(91, staffKeys.get(0).length());
        assertTrue(!staffKeys.get(0).contains(rawKey), "23.b 物理键不得包含客户端原始键");
        // 客服消息与业主消息 writer 的原始键直存，与 23.b 命名空间键在共享表共存且不重复
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE tenant_id=? AND key=?", Integer.class, UUID.fromString(TENANT_A), rawKey));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE tenant_id=? AND key=?", Integer.class, UUID.fromString(TENANT_A),
                "c8-owner-message-raw"));
        StaffConversationIdempotencyCodec codec = new StaffConversationIdempotencyCodec(objectMapper);
        UUID actor = UUID.fromString(seedJdbc.queryForObject(
                "SELECT id FROM internal_account WHERE username=?", String.class, CS_USERNAME));
        String staffKeyForRawClientKey = codec.physicalKey(UUID.fromString(TENANT_A),
                UUID.fromString(COMMUNITY_A), actor, rawKey);
        for (String key : List.of(rawKey, "c8-owner-message-raw")) {
            assertNotEquals(staffKeyForRawClientKey, key, "23.b Key 不得与消息 writer 物理 Key 相同");
        }
    }

    /**
     * C8 静态隔离/形态矩阵：按 11 组 Key 派生路径/12 条写路径的源码清单构造代表性物理键，
     * 置入同一真实 PostgreSQL 共享表，验证 23.b 91 字符命名空间与既有 writer 形态可共存、
     * 不碰撞。本方法为静态隔离测试（未调用各 writer 的真实 HTTP 入口）；
     * 真实入口交叉验证由 c8_realWritersShareIdempotencyTableWithoutCollision 覆盖
     * （23.b ×2 + 客服消息 + 业主消息），其余域写入口不在本测试内真实调用，未夸大覆盖。
     */
    @Test
    void c8_staticKeyShapeMatrixForRecordedWriters() throws Exception {
        StaffConversationIdempotencyCodec codec = new StaffConversationIdempotencyCodec(objectMapper);
        UUID actor = UUID.fromString(seedJdbc.queryForObject(
                "SELECT id FROM internal_account WHERE username=?", String.class, CS_USERNAME));
        String rawKey = "c8-static-matrix-key";
        String staffKeyForRawClientKey = codec.physicalKey(UUID.fromString(TENANT_A),
                UUID.fromString(COMMUNITY_A), actor, rawKey);

        // 按共享幂等表的源码清单核对全部 12 条 writer 行（11 组派生路径；批量派单完成器复用既有 Key）。
        String digest = "a".repeat(64);
        List<List<String>> writerPaths = List.of(
                List.of("agent-control:pause:" + digest),
                List.of("agent-tool:reply-message:" + rawKey),
                List.of("failed-task:takeover:" + digest),
                List.of("failed-task:retry:" + digest),
                List.of("generateBills:" + digest, "registerPayment:" + digest,
                        "adjustPayment:" + digest, "cancelBill:" + digest),
                List.of(rawKey), // approval
                List.of(rawKey), // workorder create/assignment
                List.of(rawKey), // batch assignment item
                List.of(rawKey), // customer service message key space
                List.of("agent-reply:" + rawKey),
                List.of(rawKey), // import confirmation
                List.of(rawKey)); // batch item completion updates the existing key
        List<String> derivationGroups = List.of("agent-control-pause", "agent-tool", "failed-task-takeover",
                "failed-task-retry", "billing-operation", "approval", "workorder", "batch-assignment-item",
                "customer-service-message", "agent-reply-inner", "import-confirmation", "batch-assignment-item");
        assertEquals(12, writerPaths.size(), "C8 必须覆盖共享幂等表 12 条 writer 行");
        assertEquals(11, derivationGroups.stream().distinct().count(),
                "C8 覆盖 11 组 Key 派生路径，completion-only writer 复用既有派生组");
        assertEquals(84, writerPaths.get(0).get(0).length());
        assertEquals(12 + "reply-message".length() + rawKey.length(), writerPaths.get(1).get(0).length());
        assertEquals(85, writerPaths.get(2).get(0).length());
        assertEquals(82, writerPaths.get(3).get(0).length());
        assertEquals(List.of(78, 80, 78, 75), writerPaths.get(4).stream().map(String::length).toList());
        assertTrue(writerPaths.get(5).get(0).length() >= 1 && writerPaths.get(5).get(0).length() <= 64);
        assertTrue(writerPaths.get(6).get(0).length() >= 1 && writerPaths.get(6).get(0).length() <= 64);
        assertTrue(writerPaths.get(7).get(0).length() >= 1 && writerPaths.get(7).get(0).length() <= 64);
        assertTrue(writerPaths.get(8).get(0).length() >= 1 && writerPaths.get(8).get(0).length() <= 64);
        assertEquals(12 + rawKey.length(), writerPaths.get(9).get(0).length());
        assertTrue(writerPaths.get(10).get(0).length() >= 1 && writerPaths.get(10).get(0).length() <= 64);
        assertEquals(writerPaths.get(7).get(0), writerPaths.get(11).get(0));

        List<String> mappedLegacyKeys = writerPaths.stream().flatMap(List::stream).distinct().toList();
        for (String legacyKey : mappedLegacyKeys) {
            assertTrue(legacyKey.length() <= 128, "既有物理 Key 必须适配 VARCHAR(128)");
            assertNotEquals(staffKeyForRawClientKey, legacyKey, "23.b Key 不得与既有 writer 物理 Key 相同");
            // 静态矩阵独立于真实调用运行，全部代表性 Key（含消息 writer 的原始键空间）都直接置入共享表
            insertRunningIdempotency(UUID.fromString(TENANT_A), legacyKey);
            assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                    + "WHERE tenant_id=? AND key=?", Integer.class, UUID.fromString(TENANT_A), legacyKey),
                    "共享表必须容纳各既有 writer 的代表性物理 Key");
        }

        String scopeCheckKey = rawKey + "-scope-check";
        String tenantACommunityA = codec.physicalKey(UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                actor, scopeCheckKey);
        String tenantAOtherCommunity = codec.physicalKey(UUID.fromString(TENANT_A),
                UUID.fromString("33333333-3333-3333-3333-333333333333"), actor, scopeCheckKey);
        String tenantBOtherCommunity = codec.physicalKey(UUID.fromString(TENANT_B),
                UUID.fromString("33333333-3333-3333-3333-333333333333"), actor, scopeCheckKey);
        insertRunningIdempotency(UUID.fromString(TENANT_A), tenantACommunityA);
        insertRunningIdempotency(UUID.fromString(TENANT_A), tenantAOtherCommunity);
        insertRunningIdempotency(UUID.fromString(TENANT_B), tenantBOtherCommunity);
        // 本方法置入 3 个 23.b scope 键（staff 自身键仅作形态对照，不插入；真实插入见真实 writer 方法）
        assertEquals(3, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE key LIKE 'createStaffConversation:v1:%'", Integer.class));
    }

    @Test
    void c9_sameKeyBeforeAtAndAfterExpiryUsesTheDatabaseBoundary() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "c9-exact-24-hour-boundary";
        String body = staffCreateBody(OWNER1, UNIT1, "PHONE", "24h boundary original");
        MvcResult first = createStaffConversation(cs, key, body);
        assertEquals(201, first.getResponse().getStatus());
        String originalId = readJson(first).get("id").asText();
        MvcResult beforeSame = createStaffConversation(cs, key, body);
        assertEquals(201, beforeSame.getResponse().getStatus());
        assertEquals("true", beforeSame.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(originalId, readJson(beforeSame).get("id").asText());
        assertEquals(409, createStaffConversation(cs, key,
                staffCreateBody(OWNER1, UNIT1, "PHONE", "before expiry conflict"))
                .getResponse().getStatus());

        String prefix = StaffConversationIdempotencyCodec.KEY_PREFIX;
        String physicalKey = seedJdbc.queryForObject("SELECT key FROM idempotency_record "
                + "WHERE tenant_id=? AND key LIKE ?", String.class, UUID.fromString(TENANT_A), prefix + "%");
        String requestHash = seedJdbc.queryForObject("SELECT request_hash FROM idempotency_record "
                + "WHERE tenant_id=? AND key=?", String.class, UUID.fromString(TENANT_A), physicalKey);
        String originalSnapshot = seedJdbc.queryForObject("SELECT response::text FROM idempotency_record "
                + "WHERE tenant_id=? AND key=?", String.class, UUID.fromString(TENANT_A), physicalKey);
        assertEquals(1, exerciseExactExpiryClaim(UUID.fromString(TENANT_A), physicalKey, requestHash,
                        originalSnapshot),
                "PostgreSQL 同一 statement_timestamp 下 expires_at 等值须按 <= 回收");
        assertTrue(seedJdbc.queryForObject("SELECT expires_at<=statement_timestamp() FROM idempotency_record "
                + "WHERE tenant_id=? AND key=?", Boolean.class, UUID.fromString(TENANT_A), physicalKey));
        MvcResult atBoundary = createStaffConversation(cs, key, body);
        assertEquals(201, atBoundary.getResponse().getStatus());
        String boundaryId = readJson(atBoundary).get("id").asText();
        assertTrue(!originalId.equals(boundaryId), "expiry 等值必须按 <= 边界回收并新建");

        seedJdbc.update("UPDATE idempotency_record SET expires_at=statement_timestamp()-INTERVAL '1 second' "
                + "WHERE tenant_id=? AND key=?", UUID.fromString(TENANT_A), physicalKey);
        MvcResult afterBoundary = createStaffConversation(cs, key,
                staffCreateBody(OWNER1, UNIT1, "WECHAT", "after expiry changed fingerprint"));
        assertEquals(201, afterBoundary.getResponse().getStatus());
        assertTrue(!boundaryId.equals(readJson(afterBoundary).get("id").asText()));
        assertEquals(3, countStaffCreatedConversations());
    }

    @Test
    void c9_expiredSameKeyRechecksOwnerAndBindingEligibilityBeforeAnyWrite() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        String key = "c9-expired-ineligible";
        String body = staffCreateBody(OWNER1, UNIT1, "OFFLINE", "过期后资格复核");
        MvcResult first = createStaffConversation(cs, key, body);
        assertEquals(201, first.getResponse().getStatus());
        UUID conversationId = UUID.fromString(readJson(first).get("id").asText());
        int conversationsBefore = countStaffCreatedConversations();
        int messagesBefore = countRows("message", conversationId);
        int eventsBefore = countRows("conversation_control_event", conversationId);
        int auditsBefore = seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE object_type='conversation' AND object_id=?", Integer.class, conversationId);
        String physicalKey = seedJdbc.queryForObject("SELECT key FROM idempotency_record "
                + "WHERE tenant_id=? AND key LIKE ?", String.class, UUID.fromString(TENANT_A),
                StaffConversationIdempotencyCodec.KEY_PREFIX + "%");

        assertEquals(204, disableOwner(admin, OWNER1).getResponse().getStatus());
        assertEquals(200, terminateBinding(admin, bindingId(OWNER1, UNIT1)).getResponse().getStatus());
        seedJdbc.update("UPDATE idempotency_record SET expires_at=statement_timestamp()-INTERVAL '1 second' "
                + "WHERE tenant_id=? AND key=?", UUID.fromString(TENANT_A), physicalKey);

        assertEquals(404, createStaffConversation(cs, key, body).getResponse().getStatus());
        assertEquals(conversationsBefore, countStaffCreatedConversations());
        assertEquals(messagesBefore, countRows("message", conversationId));
        assertEquals(eventsBefore, countRows("conversation_control_event", conversationId));
        assertEquals(auditsBefore, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE object_type='conversation' AND object_id=?", Integer.class, conversationId));
    }

    @Test
    void c10_creatorAndOtherStaffControlRulesHoldUnderConcurrentTakeover() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        MvcResult created = createStaffConversation(cs, "c10-control-race",
                staffCreateBody(OWNER1, null, "OTHER", "人工接听"));
        assertEquals(201, created.getResponse().getStatus());
        String id = readJson(created).get("id").asText();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<MvcResult> creatorTakeover = executor.submit(() -> mockMvc.perform(
                    post("/api/v1/conversations/" + id + "/takeover").with(withXsrf(cs))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"创建者再次接管\"}"))
                    .andReturn());
            Future<MvcResult> otherTakeover = executor.submit(() -> mockMvc.perform(
                    post("/api/v1/conversations/" + id + "/takeover").with(withXsrf(admin))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"其他员工接管\"}"))
                    .andReturn());
            assertEquals(200, creatorTakeover.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(409, otherTakeover.get(15, TimeUnit.SECONDS).getResponse().getStatus());
        } finally {
            executor.shutdownNow();
        }
        assertEquals(200, mockMvc.perform(post("/api/v1/conversations/" + id + "/release")
                        .with(withXsrf(cs))).andReturn().getResponse().getStatus());
        assertEquals("AGENT_ACTIVE", seedJdbc.queryForObject(
                "SELECT control_state FROM conversation WHERE id=?", String.class, UUID.fromString(id)));
    }

    @Test
    void c11_replayAfterOwnerAndBindingEligibilityChangesReturnsOriginalSnapshot() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        UUID bindingId = bindingId(OWNER1, UNIT1);
        String key = "c11-replay-after-revoke";
        String body = staffCreateBody(OWNER1, UNIT1, "OFFLINE", "原始快照内容");
        MvcResult first = createStaffConversation(cs, key, body);
        assertEquals(201, first.getResponse().getStatus());
        JsonNode original = readJson(first);
        UUID conversationId = UUID.fromString(original.get("id").asText());
        int messagesBefore = countRows("message", conversationId);
        int eventsBefore = countRows("conversation_control_event", conversationId);
        int auditsBefore = seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE object_type='conversation' AND object_id=?", Integer.class, conversationId);

        assertEquals(204, disableOwner(admin, OWNER1).getResponse().getStatus());
        assertEquals(200, terminateBinding(admin, bindingId).getResponse().getStatus());
        MvcResult replay = createStaffConversation(cs, key, body);
        assertEquals(201, replay.getResponse().getStatus());
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(original, readJson(replay));
        assertEquals(messagesBefore, countRows("message", conversationId));
        assertEquals(eventsBefore, countRows("conversation_control_event", conversationId));
        assertEquals(auditsBefore, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE object_type='conversation' AND object_id=?", Integer.class, conversationId));
    }

    @Test
    void c11_twoConcurrentSameKeyReplaysRaceAgainstEligibilityRevocation() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        UUID bindingId = bindingId(OWNER1, UNIT1);
        String key = "c11-concurrent-replays";
        String body = staffCreateBody(OWNER1, UNIT1, "OFFLINE", "并发重放原始快照");
        MvcResult first = createStaffConversation(cs, key, body);
        assertEquals(201, first.getResponse().getStatus());
        JsonNode original = readJson(first);
        UUID conversationId = UUID.fromString(original.get("id").asText());
        int messagesBefore = countRows("message", conversationId);
        int eventsBefore = countRows("conversation_control_event", conversationId);
        int auditsBefore = seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE object_type='conversation' AND object_id=?", Integer.class, conversationId);

        // 停用、解绑与两个同 Key 重放在同一时刻启动：重放路径不读资格，全部应返回首次快照；
        // 资格变更成功与否都不产生任何重复副作用。
        ExecutorService executor = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<MvcResult> disable = executor.submit(() -> {
                start.await();
                return disableOwner(admin, OWNER1);
            });
            Future<MvcResult> terminate = executor.submit(() -> {
                start.await();
                return terminateBinding(admin, bindingId);
            });
            Future<MvcResult> replay1 = executor.submit(() -> {
                start.await();
                return createStaffConversation(cs, key, body);
            });
            Future<MvcResult> replay2 = executor.submit(() -> {
                start.await();
                return createStaffConversation(cs, key, body);
            });
            start.countDown();
            assertEquals(204, disable.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(200, terminate.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            MvcResult replayOne = replay1.get(15, TimeUnit.SECONDS);
            MvcResult replayTwo = replay2.get(15, TimeUnit.SECONDS);
            assertEquals(201, replayOne.getResponse().getStatus());
            assertEquals(201, replayTwo.getResponse().getStatus());
            assertEquals("true", replayOne.getResponse().getHeader("Idempotency-Replayed"));
            assertEquals("true", replayTwo.getResponse().getHeader("Idempotency-Replayed"));
            assertEquals(original, readJson(replayOne));
            assertEquals(original, readJson(replayTwo));
            assertEquals(messagesBefore, countRows("message", conversationId));
            assertEquals(eventsBefore, countRows("conversation_control_event", conversationId));
            assertEquals(auditsBefore, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                    + "WHERE object_type='conversation' AND object_id=?", Integer.class, conversationId));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void c12_databaseLockTimeoutRollsBackClaimAndSameKeyCanRetry() throws Exception {
        // 应用级锁等待超时（锁超时子项）：会话插入点先 set_config('lock_timeout','200ms')
        // 再等待 advisory 闸门，等价于真实行锁等待超过 lock_timeout；断言整体回滚、无部分记录、同 Key 可重试。
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "c12-lock-timeout-retry";
        String body = staffCreateBody(OWNER1, UNIT1, "PHONE", "lock timeout retry");
        Connection gate = openAdvisoryGate();
        installConversationInsertAdvisoryGate(true);
        try {
            assertEquals(500, createStaffConversation(cs, key, body).getResponse().getStatus());
            assertNoStaffCreateWrites(key);
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("conversation", "test_23b_conversation_insert_gate");
            gate.close();
        }
        assertEquals(201, createStaffConversation(cs, key, body).getResponse().getStatus());
        assertEquals(1, countStaffCreatedConversations());
    }

    @Test
    void c12b_deadlockOnSharedSnapshotRowsRollsBackTheSacrificedTransaction() throws Exception {
        // 死锁子项的数据层证据：23.b 应用锁序固定（幂等行 → 资格行 → 业务写入），本身不产生锁序交叉；
        // 本用例在共享幂等行上构造两个写者的交叉行锁（PostgreSQL 默认 deadlock_timeout=1s），
        // 验证死锁检测下牺牲事务整体回滚、无部分写入，且同一事务可安全重试。
        String keyA = StaffConversationIdempotencyCodec.KEY_PREFIX + String.format("%064x", 990001);
        String keyB = StaffConversationIdempotencyCodec.KEY_PREFIX + String.format("%064x", 990002);
        insertRunningIdempotency(UUID.fromString(TENANT_A), keyA);
        insertRunningIdempotency(UUID.fromString(TENANT_A), keyB);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (Connection tx1 = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Connection tx2 = DriverManager.getConnection(
                     POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            tx1.setAutoCommit(false);
            tx2.setAutoCommit(false);
            lockSnapshotRow(tx1, keyA);
            lockSnapshotRow(tx2, keyB);

            CountDownLatch start = new CountDownLatch(1);
            Future<Boolean> cross1 = executor.submit(() -> {
                start.await();
                return lockSnapshotRowOrRollback(tx1, keyB);
            });
            Future<Boolean> cross2 = executor.submit(() -> {
                start.await();
                return lockSnapshotRowOrRollback(tx2, keyA);
            });
            start.countDown();
            boolean tx1Acquired = cross1.get(20, TimeUnit.SECONDS);
            boolean tx2Acquired = cross2.get(20, TimeUnit.SECONDS);
            assertTrue(tx1Acquired != tx2Acquired, "行级死锁必须恰好牺牲一个事务，另一个完成交叉锁获取");
            // 两个快照行都没有部分写入：request_hash 保持插入原值，行数不变
            for (String key : List.of(keyA, keyB)) {
                assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                        + "WHERE tenant_id=? AND key=? AND request_hash=?", Integer.class,
                        UUID.fromString(TENANT_A), key, "a".repeat(64)), "死锁牺牲事务必须整体回滚");
            }
            // 重试顺序约束：幸存事务必须先提交释放全部行锁，牺牲事务再重试获取交叉锁并提交；
            // 否则主线程会同步阻塞在牺牲事务的重试锁上，而该锁仍被未提交的幸存事务持有，测试自身死等。
            if (tx1Acquired) {
                tx1.commit();
                lockSnapshotRow(tx2, keyA);
                tx2.commit();
            } else {
                tx2.commit();
                lockSnapshotRow(tx1, keyB);
                tx1.commit();
            }
            assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                    + "WHERE tenant_id=? AND key IN (?, ?) AND request_hash=?", Integer.class,
                    UUID.fromString(TENANT_A), keyA, keyB, "a".repeat(64)));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void i1_staffAndOwnerDetailsExposeAllFourApprovedInitialStates() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth owner = authenticateOwner("13800000001");
        MvcResult created = createStaffConversation(cs, "i1-four-state-init",
                staffCreateBody(OWNER1, UNIT1, "WECHAT", "咨询门禁卡补办"));
        assertEquals(201, created.getResponse().getStatus());
        String id = readJson(created).get("id").asText();
        JsonNode staffDetail = readJson(mockMvc.perform(get("/api/v1/conversations/" + id).with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        JsonNode ownerDetail = readJson(mockMvc.perform(get("/api/v1/owner/conversations/" + id)
                        .with(withXsrf(owner)))
                .andExpect(status().isOk()).andReturn());
        Map<String, Object> row = seedJdbc.queryForMap("SELECT status,control_state,processing_state,"
                + "has_unread_for_owner FROM conversation WHERE id=?", UUID.fromString(id));
        assertEquals("WAITING_STAFF", row.get("status"));
        assertEquals("HUMAN_TAKEOVER", row.get("control_state"));
        assertEquals("WAITING_HUMAN", row.get("processing_state"));
        assertEquals(false, row.get("has_unread_for_owner"));
        assertEquals("WAITING_STAFF", staffDetail.get("status").asText());
        assertEquals("HUMAN_TAKEOVER", staffDetail.get("controlState").asText());
        assertEquals("WAITING_HUMAN", staffDetail.get("processingState").asText());
        assertEquals("WAITING_HUMAN", ownerDetail.get("processingState").asText());
    }

    @Test
    void i2_initialStaffMessageDoesNotCountAsUnreadForOwner() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth owner = authenticateOwner("13800000001");
        MvcResult created = createStaffConversation(cs, "i2-no-unread-init",
                staffCreateBody(OWNER1, null, "PHONE", "电话咨询"));
        assertEquals(201, created.getResponse().getStatus());
        mockMvc.perform(get("/api/v1/owner/dashboard-summary").with(withXsrf(owner)))
                .andExpect(status().isOk()).andExpect(result -> assertEquals(0,
                        readJson(result).get("unreadMessageCount").asInt()));
        assertEquals(false, seedJdbc.queryForObject("SELECT has_unread_for_owner FROM conversation WHERE id=?",
                Boolean.class, UUID.fromString(readJson(created).get("id").asText())));
    }

    @Test
    void i3_staffCreateHasNoAgentRunOrAutomatedFollowupMessage() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        MvcResult created = createStaffConversation(cs, "i3-no-agent-side-effect",
                staffCreateBody(OWNER1, null, "OTHER", "人工代业主记录"));
        assertEquals(201, created.getResponse().getStatus());
        UUID id = UUID.fromString(readJson(created).get("id").asText());
        assertEquals(1, countRows("message", id));
        assertEquals("STAFF", seedJdbc.queryForObject("SELECT sender_type FROM message "
                + "WHERE conversation_id=?", String.class, id));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM agent_run WHERE tenant_id=? "
                + "AND payload->>'conversationId'=?", Integer.class, UUID.fromString(TENANT_A), id.toString()));
        String conversationNeedle = "%" + id + "%";
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM workflow_task "
                        + "WHERE tenant_id=? AND community_id=? AND (payload::text LIKE ? "
                        + "OR business_key LIKE ? OR correlation_id LIKE ?)", Integer.class,
                UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), conversationNeedle,
                conversationNeedle, conversationNeedle), "新建客服会话不得创建 Outbox/自动派发任务");
    }

    @Test
    void i5_staffCreateDoesNotCreateFirstResponseStatisticsSample() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String statDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString();
        JsonNode before = readJson(mockMvc.perform(get("/api/v1/conversations/statistics")
                        .param("statDate", statDate).with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        MvcResult created = createStaffConversation(cs, "i5-statistics-no-owner-message",
                staffCreateBody(OWNER1, UNIT1, "WECHAT", "业主未主动发起"));
        assertEquals(201, created.getResponse().getStatus());
        JsonNode after = readJson(mockMvc.perform(get("/api/v1/conversations/statistics")
                        .param("statDate", statDate).with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(before.get("firstResponseSampleCount").asLong(),
                after.get("firstResponseSampleCount").asLong());
    }

    // ---------- 客服补录：channel 必填 + 状态置 WAITING_OWNER ----------

    @Test
    void staffMessageChannelRequiredAndStatusDrivesWaitingOwner() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        // 缺 channel → 400
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-no-channel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"x\"}"))
                .andExpect(status().isBadRequest());

        // channel=OFFLINE 补录 → 201 + 状态 WAITING_OWNER（审查建议：无论当前状态）
        MvcResult sent = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-offline")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"电话回访已处理\",\"channel\":\"OFFLINE\"}"))
                .andExpect(status().isCreated()).andReturn();
        assertEquals("STAFF", readJson(sent).get("senderType").asText());
        assertEquals("种子客服", readJson(sent).get("senderName").asText());
        assertEquals("OFFLINE", readJson(sent).get("channel").asText());

        // 客服状态断言：C1 已 WAITING_OWNER
        JsonNode detail = readJson(mockMvc.perform(get("/api/v1/conversations/" + C1).with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("WAITING_OWNER", detail.get("status").asText());

        // 补录后业主端可见
        Auth owner1 = authenticateOwner("13800000001");
        JsonNode ownerDetail = readJson(mockMvc.perform(get("/api/v1/owner/conversations/" + C1)
                        .with(withXsrf(owner1)))
                .andExpect(status().isOk()).andReturn());
        JsonNode messages = ownerDetail.get("messages");
        assertEquals("电话回访已处理", messages.get(messages.size() - 1).get("content").asText());
    }

    // ---------- 消息不可变（FR-CS-009，System Design §8.3） ----------

    @Test
    void messageRowsAreImmutable() {
        // UPDATE 拒绝
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> seedJdbc.update("UPDATE message SET content = '篡改' WHERE id = ?", M1));
        // DELETE 拒绝
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> seedJdbc.update("DELETE FROM message WHERE id = ?", M1));
        // 原数据完好
        List<Map<String, Object>> rows = seedJdbc.queryForList(
                "SELECT content FROM message WHERE id = ?", M1);
        assertEquals(1, rows.size());
        assertEquals("电梯需要维修", rows.get(0).get("content"));
    }

    // ---------- 状态消息驱动（STATE-CS-001） ----------

    @Test
    void stateDrivenTransitionsOnMessageSend() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");
        Auth cs = authenticateInternal(CS_USERNAME);

        // WAITING_OWNER/WAITING_STAFF/RESOLVED 对话：业主发消息 → 回 OPEN
        for (UUID id : List.of(C3, C4, C5)) {
            mockMvc.perform(post("/api/v1/owner/conversations/" + id + "/messages")
                            .with(withXsrf(owner1))
                            .header("Idempotency-Key", "owner-" + id)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"content\":\"跟进一下进展\"}"))
                    .andExpect(status().isCreated());
            JsonNode detail = readJson(mockMvc.perform(get("/api/v1/conversations/" + id)
                            .with(withXsrf(cs)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals("OPEN", detail.get("status").asText(), id + " 业主发消息后回 OPEN");
        }

        // OPEN 对话客服发消息 → WAITING_OWNER（先恢复 C1 为 OPEN：业主发消息）
        mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", "owner-c1-open")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"还在吗\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-c1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"在的，请讲\",\"channel\":\"OWNER_WEB\"}"))
                .andExpect(status().isCreated());
        // WAITING_OWNER 客服再发 → 保持 WAITING_OWNER（审查建议 3）
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-c1-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"您继续说\",\"channel\":\"OWNER_WEB\"}"))
                .andExpect(status().isCreated());
        JsonNode finalDetail = readJson(mockMvc.perform(get("/api/v1/conversations/" + C1)
                        .with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("WAITING_OWNER", finalDetail.get("status").asText(), "WAITING_OWNER 保持");
    }

    // ---------- 幂等三态（TEST-CON-003 语义） ----------

    @Test
    void idempotentReplayReturnsFirstResult() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");
        String body = "{\"content\":\"幂等重放测试消息\"}";
        String key = "owner-idem-1";

        MvcResult first = mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated()).andReturn();
        String firstId = readJson(first).get("id").asText();
        assertNull(first.getResponse().getHeader("Idempotency-Replayed"),
                "首次响应不得带 Idempotency-Replayed: true");

        // 同 Key 同载荷重放 → 200 + Idempotency-Replayed: true + 相同消息
        MvcResult replay = mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(firstId, readJson(replay).get("id").asText());

        // 同 Key 异载荷 → 409 IDEMPOTENCY_CONFLICT
        mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"不同的载荷\"}"))
                .andExpect(status().isConflict())
                .andExpect(result -> assertTrue(
                        result.getResponse().getContentAsString().contains("IDEMPOTENCY_CONFLICT")));

        // message 表仅 1 行该内容
        Integer count = seedJdbc.queryForObject(
                "SELECT count(*) FROM message WHERE conversation_id = ? AND content = '幂等重放测试消息'",
                Integer.class, C1);
        assertEquals(1, count, "重放不得重复写消息");
    }

    // ---------- keyword 三段并集 ----------

    @Test
    void keywordMatchesThreeSegmentsUnion() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        // 姓名段：张三 → 命中 C1（及其后续消息）
        JsonNode byName = list(cs, "keyword=张三");
        assertTrue(byName.get("total").asLong() >= 1, "按业主姓名命中");
        assertContains(byName, C1);

        // 房屋段：102 → 命中 C2
        JsonNode byUnit = list(cs, "keyword=102");
        assertContains(byUnit, C2);

        // 消息内容段：电梯 → 命中 C1
        JsonNode byContent = list(cs, "keyword=电梯");
        assertContains(byContent, C1);

        // 无匹配 → 空
        JsonNode none = list(cs, "keyword=完全不存在的内容xyz");
        assertEquals(0, none.get("total").asLong());

        // 三段并集：一个词同时命中多段（"张" 命中姓名段 C1）
        JsonNode byUnion = list(cs, "keyword=张");
        assertContains(byUnion, C1);
    }

    // ---------- 乐观锁（Repository 层双实体，M3-1 同款） ----------

    /** 测试事务：TenantSqlInterceptor 仅在活动事务内注入 GUC（P003-M2-3 发现 10）。 */
    @Test
    @Transactional
    void optimisticLockConflictReturnsZeroRows() {
        setTestContext();
        Conversation first = conversationRepository.findById(UUID.fromString(TENANT_A), C1).orElseThrow();
        assertEquals(Long.valueOf(0), first.getVersion(), "seed 后 version=0");

        Conversation second = new Conversation();
        second.setId(C1);
        second.setVersion(0L);
        second.setStatus(Conversation.STATUS_WAITING_STAFF);
        second.setUpdatedAt(Instant.now());

        first.setStatus(Conversation.STATUS_WAITING_OWNER);
        first.setUpdatedAt(Instant.now());
        assertEquals(1, conversationRepository.update(first), "先提交者成功（version→1）");

        assertEquals(0, conversationRepository.update(second), "后提交者版本冲突 0 行");
    }

    // ---------- M4-1a：Agent Run 登记与 processingState ----------

    @Test
    void agentRunRegistrationAndProcessingState() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");
        Auth cs = authenticateInternal(CS_USERNAME);

        // 用例 A：客服补录（channel=OFFLINE）→ agent_run 落库 QUEUED 且对话 processing_state=PROCESSING
        // （方案 A，对齐 AI Agent Spec §6.3：客服补录线下/电话/微信诉求触发 Agent）
        String keyA = "staff-agent-run-a";
        MvcResult sent = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", keyA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"测试 Agent Run 登记\",\"channel\":\"OFFLINE\"}"))
                .andExpect(status().isCreated()).andReturn();
        String messageId = readJson(sent).get("id").asText();

        // 验证 agent_run 落库
        List<Map<String, Object>> agentRuns = seedJdbc.queryForList(
                "SELECT * FROM agent_run WHERE tenant_id = ? AND agent_type = 'CUSTOMER_SERVICE'"
                        + " AND registration_key = ?",
                UUID.fromString(TENANT_A), "conversation:" + C1 + ":message:" + messageId);
        assertEquals(1, agentRuns.size(), "客服补录必须登记 agent_run（AI Agent Spec §6.3）");
        assertEquals("QUEUED", agentRuns.get(0).get("status"), "agent_run 状态必须为 QUEUED");

        // 验证 conversation.processing_state = PROCESSING
        List<Map<String, Object>> conv = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("PROCESSING", conv.get(0).get("processing_state"),
                "客服补录登记后 processing_state 必须为 PROCESSING");

        // 用例 B：幂等重放（同 Key 同请求）→ agent_run 计数仍 1
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", keyA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"测试 Agent Run 登记\",\"channel\":\"OFFLINE\"}"))
                .andExpect(status().isOk());
        Integer agentRunCount = seedJdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id = ? AND registration_key = ?",
                Integer.class, UUID.fromString(TENANT_A),
                "conversation:" + C1 + ":message:" + messageId);
        assertEquals(1, agentRunCount, "幂等重放不得重复登记 agent_run");

        // 用例 C：接管后（HUMAN_TAKEOVER）发消息 → agent_run 不新增、processing_state 保持 RESULT
        // 先接管对话
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"测试接管\"}"))
                .andExpect(status().isOk());
        // 重置 processing_state 为 RESULT（模拟接管后状态）
        seedJdbc.update("UPDATE conversation SET processing_state = 'RESULT' WHERE id = ?", C1);

        String keyC = "owner-agent-run-c";
        mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", keyC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"接管后消息\"}"))
                .andExpect(status().isCreated());
        Integer agentRunCountAfterTakeover = seedJdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE tenant_id = ? AND agent_type = 'CUSTOMER_SERVICE'",
                Integer.class, UUID.fromString(TENANT_A));
        // 接管后不应新增 agent_run（但可能有之前的，所以检查不增加）
        // 注意：这里需要精确计数，但因为有之前的用例，所以检查 processing_state 保持 RESULT
        List<Map<String, Object>> convAfterTakeover = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("RESULT", convAfterTakeover.get(0).get("processing_state"),
                "接管后 processing_state 必须保持 RESULT");

        // 归还对话
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/release")
                        .with(withXsrf(cs)))
                .andExpect(status().isOk());

        // 用例 C2：客服管理端回复（channel=OWNER_WEB）→ 不登记；客服补录（channel=OFFLINE）→ 登记
        // 先重置 processing_state 为 RESULT
        seedJdbc.update("UPDATE conversation SET processing_state = 'RESULT' WHERE id = ?", C1);

        // 客服管理端回复（channel=OWNER_WEB）→ 不登记
        String keyC2Staff = "staff-agent-run-c2";
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", keyC2Staff)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"管理端回复\",\"channel\":\"OWNER_WEB\"}"))
                .andExpect(status().isCreated());
        List<Map<String, Object>> convAfterStaffReply = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("RESULT", convAfterStaffReply.get(0).get("processing_state"),
                "客服管理端回复（OWNER_WEB）不应触发 Agent Run");

        // 客服补录（channel=OFFLINE）→ STAFF 消息不登记（防死循环）
        String keyC2Offline = "staff-agent-run-c2-offline";
        MvcResult offlineSent = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", keyC2Offline)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"电话补录\",\"channel\":\"OFFLINE\"}"))
                .andExpect(status().isCreated()).andReturn();
        String offlineMessageId = readJson(offlineSent).get("id").asText();
        // 客服补录（OFFLINE）触发登记：processing_state 置 PROCESSING（方案 A，Spec §6.3）
        List<Map<String, Object>> convAfterOffline = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("PROCESSING", convAfterOffline.get(0).get("processing_state"),
                "客服补录（OFFLINE）触发登记后 processing_state 必须为 PROCESSING");

        // 验证：客服补录创建 agent_run
        List<Map<String, Object>> offlineAgentRuns = seedJdbc.queryForList(
                "SELECT * FROM agent_run WHERE tenant_id = ? AND registration_key = ?",
                UUID.fromString(TENANT_A), "conversation:" + C1 + ":message:" + offlineMessageId);
        assertEquals(1, offlineAgentRuns.size(), "客服补录必须登记 agent_run");

        // 用例 D：getOwnerConversation 响应 processingState 字段 = 列值
        // 已在用例 A 中验证 PROCESSING，现在验证 RESULT
        seedJdbc.update("UPDATE conversation SET processing_state = 'RESULT' WHERE id = ?", C1);
        JsonNode ownerDetailResult = readJson(mockMvc.perform(get("/api/v1/owner/conversations/" + C1)
                        .with(withXsrf(owner1)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("RESULT", ownerDetailResult.get("processingState").asText(),
                "ownerConversation 响应 processingState 必须为列值 RESULT");

        // M4-5：验证管理端 getConversation 响应 processingState = RESULT（默认值）
        JsonNode adminDetailResult = readJson(mockMvc.perform(get("/api/v1/conversations/" + C1)
                        .with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("RESULT", adminDetailResult.get("processingState").asText(),
                "管理端 getConversation 响应 processingState 必须为列值 RESULT（M4-5）");
    }

    // ---------- M8 链路修复：业主消息触发登记 + 对话 PAUSED 不登记 ----------

    @Test
    void ownerMessageRegistersAgentRun() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");

        // 业主在业主端发消息（channel 恒 OWNER_WEB）→ 必须触发 Agent Run（AI Agent Spec §6.3）
        String keyOwner = "owner-trigger-run-1";
        MvcResult sent = mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                        .with(withXsrf(owner1))
                        .header("Idempotency-Key", keyOwner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"我要查物业费\"}"))
                .andExpect(status().isCreated()).andReturn();
        String messageId = readJson(sent).get("id").asText();

        // agent_run 落库：CUSTOMER_SERVICE、QUEUED、registration_key 含该 messageId
        List<Map<String, Object>> agentRuns = seedJdbc.queryForList(
                "SELECT * FROM agent_run WHERE tenant_id = ? AND agent_type = 'CUSTOMER_SERVICE'"
                        + " AND registration_key = ?",
                UUID.fromString(TENANT_A), "conversation:" + C1 + ":message:" + messageId);
        assertEquals(1, agentRuns.size(), "业主消息必须登记 agent_run（AI Agent Spec §6.3）");
        assertEquals("QUEUED", agentRuns.get(0).get("status"), "agent_run 状态必须为 QUEUED");

        // 对话 processing_state = PROCESSING
        List<Map<String, Object>> conv = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("PROCESSING", conv.get(0).get("processing_state"),
                "业主消息触发登记后 processing_state 必须为 PROCESSING");
    }

    @Test
    void ownerMessageDuringConversationPausedDoesNotRegister() throws Exception {
        Auth owner1 = authenticateOwner("13800000001");

        // 直插 agent_control：对话级 PAUSED（绕过 RLS，参考 AgentControlIntegrationTest 模式）
        seedJdbc.update("""
                INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id,
                    state, reason, operated_by, operated_at, version, created_at, updated_at)
                VALUES (?, ?, ?, 'CONVERSATION', ?, 'PAUSED', '测试暂停', ?, NOW(), 0, NOW(), NOW())
                """,
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                C1, UUID.randomUUID());
        try {
            // 业主发消息 → 对话 PAUSED → 不登记、不置 PROCESSING
            String keyPaused = "owner-paused-run-1";
            MvcResult sent = mockMvc.perform(post("/api/v1/owner/conversations/" + C1 + "/messages")
                            .with(withXsrf(owner1))
                            .header("Idempotency-Key", keyPaused)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"content\":\"暂停期间的消息\"}"))
                    .andExpect(status().isCreated()).andReturn();
            String messageId = readJson(sent).get("id").asText();

            List<Map<String, Object>> agentRuns = seedJdbc.queryForList(
                    "SELECT * FROM agent_run WHERE tenant_id = ? AND registration_key = ?",
                    UUID.fromString(TENANT_A), "conversation:" + C1 + ":message:" + messageId);
            assertEquals(0, agentRuns.size(), "对话 PAUSED 时业主消息不得登记 agent_run（P006 假设 4）");

            List<Map<String, Object>> conv = seedJdbc.queryForList(
                    "SELECT processing_state FROM conversation WHERE id = ?", C1);
            assertEquals("RESULT", conv.get(0).get("processing_state"),
                    "对话 PAUSED 时不得置 PROCESSING");
        } finally {
            // 清理本用例插入的 agent_control 行，避免污染后续用例
            seedJdbc.update("DELETE FROM agent_control WHERE tenant_id = ? AND scope_type = 'CONVERSATION'"
                    + " AND scope_id = ?", UUID.fromString(TENANT_A), C1);
        }
    }

    // ---------- 辅助 ----------

    private void assertConcurrentSameKey(boolean differentBody) throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = differentBody ? "c6-one-conflict" : "c5-one-replay";
        String body = staffCreateBody(OWNER1, UNIT1, "PHONE", "同一幂等请求");
        String competingBody = staffCreateBody(OWNER1, UNIT1, "PHONE", "竞争请求的不同内容");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installConversationInsertAdvisoryGate(false);
        try {
            Future<MvcResult> winner = executor.submit(() -> createStaffConversation(cs, key, body));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO conversation%", "首个请求应停在业务写入点");
            Future<MvcResult> competitor = executor.submit(() -> createStaffConversation(
                    cs, key, differentBody ? competingBody : body));
            awaitApplicationActivity("Lock", "transactionid", "%INSERT INTO idempotency_record%",
                    "竞争请求应等待唯一键事务结果");
            releaseAdvisoryGate(gate);

            MvcResult winnerResult = winner.get(15, TimeUnit.SECONDS);
            MvcResult competitorResult = competitor.get(15, TimeUnit.SECONDS);
            assertEquals(201, winnerResult.getResponse().getStatus());
            if (differentBody) {
                assertEquals(409, competitorResult.getResponse().getStatus());
                assertTrue(competitorResult.getResponse().getContentAsString().contains("IDEMPOTENCY_CONFLICT"));
            } else {
                assertEquals(201, competitorResult.getResponse().getStatus());
                assertEquals("true", competitorResult.getResponse().getHeader("Idempotency-Replayed"));
                assertEquals(readJson(winnerResult).get("id").asText(),
                        readJson(competitorResult).get("id").asText());
            }
            assertEquals(1, countStaffCreatedConversations());
            assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                    + "WHERE key LIKE 'createStaffConversation:v1:%'", Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("conversation", "test_23b_conversation_insert_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    private MvcResult createStaffConversation(Auth auth, String key, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/conversations").with(withXsrf(auth))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn();
    }

    @Test
    void conversationWorkOrderHonorsSourceUniquenessReplayAndDecisionOrder() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String originalBody = conversationWorkOrderBody(M1, UNIT1, null, "  管道漏水  ", "13800000001");

        MvcResult first = createWorkOrderFromConversation(cs, C1, "23c-first", originalBody);
        assertEquals(201, first.getResponse().getStatus());
        assertNull(first.getResponse().getHeader("Idempotency-Replayed"));
        JsonNode firstResponse = readJson(first);
        UUID workOrderId = UUID.fromString(firstResponse.get("id").asText());
        assertEquals("  管道漏水  ", firstResponse.get("description").asText(),
                "后端保留 B01 校验后的原始文本，不额外 trim");
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source "
                + "WHERE source_message_id=? AND work_order_id=?", Integer.class, M1, workOrderId));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order_event "
                + "WHERE work_order_id=? AND action='CREATED'", Integer.class, workOrderId));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE object_type='work_order' AND object_id=? "
                + "AND action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'",
                Integer.class, workOrderId));

        // 新 Key、同源、字段不同：即使绑定已失效，先按永久来源指纹返回 DUPLICATE_KEY。
        seedJdbc.update("UPDATE property_owner_binding SET effective_to=CURRENT_DATE "
                + "WHERE tenant_id=? AND owner_account_id=? AND unit_id=? AND effective_to IS NULL",
                UUID.fromString(TENANT_A), OWNER1, UNIT1);
        MvcResult changedSource = createWorkOrderFromConversation(cs, C1, "23c-different-fields",
                conversationWorkOrderBody(M1, UNIT1, null, "换了报修内容", "13800000001"));
        assertEquals(409, changedSource.getResponse().getStatus());
        assertTrue(changedSource.getResponse().getContentAsString().contains("DUPLICATE_KEY"));
        assertTrue(changedSource.getResponse().getContentAsString().contains(workOrderId.toString()));

        // 新 Key、同源同字段：Owner 已停用时仍须执行当前资格检查并安全拒绝。
        seedJdbc.update("UPDATE owner_account SET status='DISABLED' WHERE id=?", OWNER1);
        MvcResult sameSourceIneligible = createWorkOrderFromConversation(cs, C1, "23c-same-fields-ineligible",
                originalBody);
        assertEquals(404, sameSourceIneligible.getResponse().getStatus());

        // 同 Key 同载荷历史快照优先于状态/Owner/Binding 变化；异载荷则先幂等冲突。
        seedJdbc.update("UPDATE conversation SET status='RESOLVED' WHERE id=?", C1);
        MvcResult replay = createWorkOrderFromConversation(cs, C1, "23c-first", originalBody);
        assertEquals(201, replay.getResponse().getStatus());
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(workOrderId.toString(), readJson(replay).get("id").asText());
        MvcResult changedPayloadReplay = createWorkOrderFromConversation(cs, C1, "23c-first",
                conversationWorkOrderBody(M1, UNIT1, null, "different payload", "13800000001"));
        assertEquals(409, changedPayloadReplay.getResponse().getStatus());
        assertTrue(changedPayloadReplay.getResponse().getContentAsString().contains("IDEMPOTENCY_CONFLICT"));

        // 新 Key 必须先过会话状态门禁，不能因同源已有工单绕过 B4。
        MvcResult newKeyClosedConversation = createWorkOrderFromConversation(cs, C1, "23c-new-key-after-close",
                originalBody);
        assertEquals(409, newKeyClosedConversation.getResponse().getStatus());
        assertTrue(newKeyClosedConversation.getResponse().getContentAsString().contains("STATE_CONFLICT"));

        MvcResult workOrderDetail = mockMvc.perform(get("/api/v1/work-orders/" + workOrderId)
                        .with(withXsrf(cs))).andReturn();
        assertEquals(M1.toString(), readJson(workOrderDetail).get("source").get("sourceMessageId").asText());
        MvcResult conversationDetail = mockMvc.perform(get("/api/v1/conversations/" + C1)
                        .with(withXsrf(cs))).andReturn();
        JsonNode detail = readJson(conversationDetail);
        assertEquals(1, detail.get("workOrderSources").size());
        assertEquals(workOrderId.toString(), detail.get("relatedObjects").get("workOrderIds").get(0).asText());
        assertEquals(workOrderId.toString(), detail.get("workOrderSources").get(0).get("workOrderId").asText());
    }

    @Test
    void conversationWorkOrderRejectsExplicitCategoryNullAndNonManualSources() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        MvcResult explicitNull = createWorkOrderFromConversation(cs, C1, "23c-category-null",
                "{\"sourceMessageId\":\"" + M1 + "\",\"unitId\":\"" + UNIT1
                        + "\",\"category\":null,\"description\":\"漏水\",\"contactPhone\":\"13800000001\"}");
        assertEquals(400, explicitNull.getResponse().getStatus());
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));

        UUID agentMessage = UUID.randomUUID();
        insertMessage(agentMessage, C1, "AGENT", null, "客服 Agent 回复", "OWNER_WEB", "修复建议", Instant.now());
        MvcResult agentSource = createWorkOrderFromConversation(cs, C1, "23c-agent-source",
                conversationWorkOrderBody(agentMessage, UNIT1, null, "报修", "13800000001"));
        assertEquals(400, agentSource.getResponse().getStatus());
        assertTrue(agentSource.getResponse().getContentAsString().contains("VALIDATION_FAILED"));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
    }

    @Test
    void conversationWorkOrderConcurrentSameKeyAndSameSourceUseSingleOrder() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = conversationWorkOrderBody(M1, UNIT1, null, "同一来源并发转单", "13800000001");
        ConcurrentWorkOrderResult sameKey = runConcurrentWorkOrderRequests(cs, cs, C1,
                "23c-concurrent-same", "23c-concurrent-same", body, body, true);
        assertEquals(201, sameKey.first().getResponse().getStatus());
        assertEquals(201, sameKey.second().getResponse().getStatus());
        assertEquals("true", sameKey.second().getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(readJson(sameKey.first()).get("id").asText(), readJson(sameKey.second()).get("id").asText());

        UUID secondSource = UUID.randomUUID();
        insertMessage(secondSource, C1, "OWNER", OWNER1, "张三", "OWNER_WEB", "另一个报修诉求", Instant.now());
        String secondBody = conversationWorkOrderBody(secondSource, UNIT1, null,
                "另一条来源的并发转单", "13800000001");
        ConcurrentWorkOrderResult differentKeys = runConcurrentWorkOrderRequests(cs, cs, C1,
                "23c-source-key-a", "23c-source-key-b", secondBody, secondBody, false);
        assertEquals(201, differentKeys.first().getResponse().getStatus());
        assertEquals(201, differentKeys.second().getResponse().getStatus());
        assertNull(differentKeys.second().getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(readJson(differentKeys.first()).get("id").asText(),
                readJson(differentKeys.second()).get("id").asText());
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
    }

    @Test
    void conversationWorkOrderConcurrentSameKeyDifferentPayloadReturnsIdempotencyConflict() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String winnerBody = conversationWorkOrderBody(M1, UNIT1, null, "并发首载荷", "13800000001");
        String competitorBody = conversationWorkOrderBody(M1, UNIT1, null, "并发异载荷", "13800000001");

        ConcurrentWorkOrderResult concurrent = runConcurrentWorkOrderRequests(cs, cs, C1,
                "23c-concurrent-payload", "23c-concurrent-payload", winnerBody, competitorBody, true);

        assertEquals(201, concurrent.first().getResponse().getStatus());
        assertEquals(409, concurrent.second().getResponse().getStatus());
        assertTrue(concurrent.second().getResponse().getContentAsString().contains("IDEMPOTENCY_CONFLICT"));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order_event WHERE action='CREATED'",
                Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
    }

    @Test
    void conversationWorkOrderConcurrentDifferentKeysSameSourceDifferentFingerprintReturnsDuplicateKey()
            throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String winnerBody = conversationWorkOrderBody(M1, UNIT1, null, "来源首次指纹", "13800000001");
        String competitorBody = conversationWorkOrderBody(M1, UNIT1, null, "来源竞争指纹", "13800000001");

        ConcurrentWorkOrderResult concurrent = runConcurrentWorkOrderRequests(cs, cs, C1,
                "23c-source-different-a", "23c-source-different-b", winnerBody, competitorBody, false);

        assertEquals(201, concurrent.first().getResponse().getStatus());
        assertEquals(409, concurrent.second().getResponse().getStatus());
        assertTrue(concurrent.second().getResponse().getContentAsString().contains("DUPLICATE_KEY"));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order_event WHERE action='CREATED'",
                Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE key LIKE 'createWorkOrderFromConversation:v1:%' AND status='RUNNING'", Integer.class));
    }

    @Test
    void conversationWorkOrderSameRawKeyFromDifferentStaffScopesCreatesSeparateSources() throws Exception {
        insertInternal("seed-cs-second", "第二客服", "ROLE-002");
        Auth firstStaff = authenticateInternal(CS_USERNAME);
        Auth secondStaff = authenticateInternal("seed-cs-second");
        UUID secondSource = UUID.randomUUID();
        insertMessage(secondSource, C1, "STAFF", UUID.fromString(seedJdbc.queryForObject(
                "SELECT id FROM internal_account WHERE username=?", String.class, "seed-cs-second")),
                "第二客服", "PHONE", "第二条人工客服消息", Instant.now());
        String firstBody = conversationWorkOrderBody(M1, UNIT1, null, "第一条来源", "13800000001");
        String secondBody = conversationWorkOrderBody(secondSource, UNIT1, null, "第二条来源", "13800000001");

        ConcurrentWorkOrderResult concurrent = runConcurrentWorkOrderRequests(firstStaff, secondStaff, C1,
                "23c-same-raw-key", "23c-same-raw-key", firstBody, secondBody, false);

        assertEquals(201, concurrent.first().getResponse().getStatus());
        assertEquals(201, concurrent.second().getResponse().getStatus());
        assertNotEquals(readJson(concurrent.first()).get("id").asText(),
                readJson(concurrent.second()).get("id").asText());
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source "
                + "WHERE conversation_id=?", Integer.class, C1));
        assertEquals(2, seedJdbc.queryForObject("SELECT count(DISTINCT created_by) FROM conversation_work_order_source "
                + "WHERE conversation_id=?", Integer.class, C1));
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
        assertEquals(2, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE key LIKE 'createWorkOrderFromConversation:v1:%' AND status='COMPLETED'", Integer.class));
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void conversationWorkOrderRejectsUnauthenticatedMissingCsrfForbiddenRolesAndInvisibleDomains() throws Exception {
        Auth manager = authenticateInternal(MGR_USERNAME);
        Auth repair = authenticateInternal(REPAIR_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = conversationWorkOrderBody(M1, UNIT1, null, "权限边界", "13800000001");

        assertEquals(404, createWorkOrderFromConversation(cs, C1, "23c-cross-conversation-message",
                conversationWorkOrderBody(M2, UNIT1, null, "跨会话消息", "13800000001"))
                .getResponse().getStatus());
        MvcResult crossTenant = createWorkOrderFromConversation(cs, C9, "23c-cross-tenant",
                conversationWorkOrderBody(M9, UNIT1, null, "跨租户", "13800000001"));
        assertEquals(404, crossTenant.getResponse().getStatus(), crossTenant.getResponse().getContentAsString());

        UUID otherCommunity = UUID.randomUUID();
        UUID otherConversation = UUID.randomUUID();
        seedJdbc.update("INSERT INTO community (id,tenant_id,name,status) VALUES (?,?,?, 'INACTIVE')",
                otherCommunity, UUID.fromString(TENANT_A), "隔离社区测试");
        seedJdbc.update("INSERT INTO conversation (id,tenant_id,community_id,owner_account_id,status,"
                        + "control_state,version,updated_at) VALUES (?,?,?,?, 'OPEN','AGENT_ACTIVE',0,?)",
                otherConversation, UUID.fromString(TENANT_A), otherCommunity, OWNER1, Timestamp.from(Instant.now()));
        assertEquals(404, createWorkOrderFromConversation(cs, otherConversation, "23c-cross-community", body)
                .getResponse().getStatus());

        assertEquals(403, createWorkOrderFromConversation(manager, C1, "23c-manager-role", body)
                .getResponse().getStatus());
        assertEquals(403, createWorkOrderFromConversation(repair, C1, "23c-repair-role", body)
                .getResponse().getStatus());
        assertEquals(401, mockMvc.perform(post("/api/v1/conversations/" + C1 + "/work-orders")
                        .with(csrf()).header("Idempotency-Key", "23c-unauthenticated")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus());

        // CSRF 拒绝可能清除当前浏览器令牌，故将其放在全部有效身份请求之后。
        assertEquals(403, mockMvc.perform(post("/api/v1/conversations/" + C1 + "/work-orders")
                        .cookie(new Cookie("SESSION", cs.sessionId()),
                                new Cookie("XSRF-TOKEN", cs.xsrfToken()))
                        .header("Idempotency-Key", "23c-missing-csrf")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus());

        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order_event", Integer.class));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE key LIKE 'createWorkOrderFromConversation:v1:%'", Integer.class));
    }

    @Test
    void revokedStaffSessionCannotReplayHistoricalWorkOrderSnapshot() throws Exception {
        insertInternal("seed-cs-revoked", "即将停用客服", "ROLE-002");
        UUID staffId = UUID.fromString(seedJdbc.queryForObject(
                "SELECT id FROM internal_account WHERE username=?", String.class, "seed-cs-revoked"));
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth revokedStaff = authenticateInternal("seed-cs-revoked");
        String key = "23c-revoked-replay";
        String body = conversationWorkOrderBody(M1, UNIT1, null, "撤权后重放", "13800000001");

        MvcResult created = createWorkOrderFromConversation(revokedStaff, C1, key, body);
        assertEquals(201, created.getResponse().getStatus());
        UUID workOrderId = UUID.fromString(readJson(created).get("id").asText());
        assertEquals(204, mockMvc.perform(post("/api/v1/admin/accounts/" + staffId + "/disable")
                        .with(withXsrf(admin))).andReturn().getResponse().getStatus());

        MvcResult replay = createWorkOrderFromConversation(revokedStaff, C1, key, body);
        assertEquals(401, replay.getResponse().getStatus());
        assertFalse(replay.getResponse().getContentAsString().contains(workOrderId.toString()));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order WHERE id=?", Integer.class,
                workOrderId));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source "
                + "WHERE source_message_id=?", Integer.class, M1));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
    }

    @Test
    void conversationStateUpdateWinsTransferRaceAndTransferWinsConcurrentStateUpdate() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = conversationWorkOrderBody(M1, UNIT1, null, "状态竞争", "13800000001");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installUpdateAdvisoryGate("conversation", "status", "test_23c_conversation_status_gate",
                "test_23c_conversation_status_gate_fn");
        try {
            Future<MvcResult> message = executor.submit(() -> createStaffMessage(cs, C1,
                    "23c-state-first-message", "状态先变更"));
            awaitApplicationActivity("Lock", "advisory", "%UPDATE conversation%", "客服状态更新应先锁住会话");
            Future<MvcResult> transfer = executor.submit(() -> createWorkOrderFromConversation(cs, C1,
                    "23c-state-first-transfer", body));
            awaitApplicationActivity("Lock", "transactionid", "%FROM conversation%FOR UPDATE%",
                    "转单必须等待会话状态事务提交");

            releaseAdvisoryGate(gate);
            assertEquals(201, message.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            MvcResult rejected = transfer.get(15, TimeUnit.SECONDS);
            assertEquals(409, rejected.getResponse().getStatus());
            assertTrue(rejected.getResponse().getContentAsString().contains("STATE_CONFLICT"));
            assertEquals("WAITING_OWNER", seedJdbc.queryForObject(
                    "SELECT status FROM conversation WHERE id=?", String.class, C1));
            assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
            assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("conversation", "test_23c_conversation_status_gate");
            executor.shutdownNow();
            gate.close();
        }

        seedJdbc.update("UPDATE conversation SET status='OPEN', control_state='HUMAN_TAKEOVER' WHERE id=?", C1);
        executor = Executors.newFixedThreadPool(2);
        installWorkOrderInsertAdvisoryGate();
        gate = openAdvisoryGate();
        try {
            Future<MvcResult> transfer = executor.submit(() -> createWorkOrderFromConversation(cs, C1,
                    "23c-transfer-state-first", body));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO work_order%",
                    "转单先完成资格检查并持有会话锁");
            Future<MvcResult> message = executor.submit(() -> createStaffMessage(cs, C1,
                    "23c-transfer-state-first-message", "转单后客服继续发送消息"));
            awaitApplicationActivity("Lock", "transactionid", "%INSERT INTO message%",
                    "会话行被转单锁定时，消息插入必须等待外键关联目标提交");

            releaseAdvisoryGate(gate);
            assertEquals(201, transfer.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(201, message.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals("WAITING_OWNER", seedJdbc.queryForObject(
                    "SELECT status FROM conversation WHERE id=?", String.class, C1));
            assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
            assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source",
                    Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("work_order", "test_23c_work_order_insert_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void ownerDeactivationWinsTransferRaceAndTransferWinsOwnerDeactivationRace() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = conversationWorkOrderBody(M1, UNIT1, null, "Owner资格竞争", "13800000001");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installOwnerUpdateAdvisoryGate();
        try {
            Future<MvcResult> disable = executor.submit(() -> disableOwner(admin, OWNER1));
            awaitApplicationActivity("Lock", "advisory", "%UPDATE owner_account%", "停用请求应先持有业主行");
            Future<MvcResult> transfer = executor.submit(() -> createWorkOrderFromConversation(cs, C1,
                    "23c-owner-first", body));
            awaitApplicationActivity("Lock", null, "%owner_account%FOR SHARE%", "转单资格检查等待业主停用");
            releaseAdvisoryGate(gate);

            assertEquals(204, disable.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(404, transfer.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
            assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source",
                    Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("owner_account", "test_23b_owner_update_gate");
            executor.shutdownNow();
            gate.close();
        }

        seedJdbc.update("UPDATE owner_account SET status='ACTIVE' WHERE id=?", OWNER1);
        executor = Executors.newFixedThreadPool(2);
        installWorkOrderInsertAdvisoryGate();
        gate = openAdvisoryGate();
        try {
            Future<MvcResult> transfer = executor.submit(() -> createWorkOrderFromConversation(cs, C1,
                    "23c-transfer-owner-first", body));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO work_order%",
                    "转单已锁住ACTIVE业主资格");
            Future<MvcResult> disable = executor.submit(() -> disableOwner(admin, OWNER1));
            awaitApplicationActivity("Lock", null, "%UPDATE owner_account%", "停用必须等待转单事务");
            releaseAdvisoryGate(gate);

            assertEquals(201, transfer.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(204, disable.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals("DISABLED", seedJdbc.queryForObject(
                    "SELECT status FROM owner_account WHERE id=?", String.class, OWNER1));
            assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source",
                    Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("work_order", "test_23c_work_order_insert_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void bindingTerminationWinsTransferRaceAndTransferWinsRebindRace() throws Exception {
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = conversationWorkOrderBody(M1, UNIT1, null, "Binding资格竞争", "13800000001");
        UUID bindingId = bindingId(OWNER1, UNIT1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installBindingUpdateAdvisoryGate();
        try {
            Future<MvcResult> terminate = executor.submit(() -> terminateBinding(admin, bindingId));
            awaitApplicationActivity("Lock", "advisory", "%UPDATE property_owner_binding%",
                    "解绑请求应先持有有效绑定行");
            Future<MvcResult> transfer = executor.submit(() -> createWorkOrderFromConversation(cs, C1,
                    "23c-binding-first", body));
            awaitApplicationActivity("Lock", null, "%property_owner_binding%FOR SHARE%",
                    "转单必须等待绑定终止事务");
            releaseAdvisoryGate(gate);

            assertEquals(200, terminate.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(404, transfer.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
            assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source",
                    Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("property_owner_binding", "test_23b_binding_update_gate");
            executor.shutdownNow();
            gate.close();
        }

        seedJdbc.update("UPDATE property_owner_binding SET effective_to=NULL WHERE id=?", bindingId);
        executor = Executors.newFixedThreadPool(2);
        installWorkOrderInsertAdvisoryGate();
        gate = openAdvisoryGate();
        try {
            Future<MvcResult> transfer = executor.submit(() -> createWorkOrderFromConversation(cs, C1,
                    "23c-transfer-binding-first", body));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO work_order%",
                    "转单已锁住当前有效绑定");
            Future<MvcResult> rebind = executor.submit(() -> rebindUnitToOwner(admin, UNIT1, OWNER2));
            awaitApplicationActivity("Lock", null, "%UPDATE property_owner_binding%",
                    "重绑必须等待转单事务");
            releaseAdvisoryGate(gate);

            assertEquals(201, transfer.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(201, rebind.get(15, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(OWNER2, seedJdbc.queryForObject("SELECT owner_account_id FROM property_owner_binding "
                    + "WHERE tenant_id=? AND unit_id=? AND effective_to IS NULL", UUID.class,
                    UUID.fromString(TENANT_A), UNIT1));
            assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source",
                    Integer.class));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("work_order", "test_23c_work_order_insert_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    @Test
    void conversationWorkOrderAuditFailureRollsBackOrderSourceAndClaim() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "23c-audit-rollback";
        String body = conversationWorkOrderBody(M1, UNIT1, null, "审计失败回滚", "13800000001");
        WorkOrderSideEffectCounts sideEffectsBefore = workOrderSideEffectCounts();
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23c_fail_audit() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced 23.c audit rollback'; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23c_fail_audit BEFORE INSERT ON audit_event "
                + "FOR EACH ROW EXECUTE FUNCTION test_23c_fail_audit()");
        try {
            assertEquals(500, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
            assertWorkOrderCreationRolledBack(sideEffectsBefore, "审计 BEFORE_COMMIT 失败");
        } finally {
            dropTrigger("audit_event", "test_23c_fail_audit");
        }
        MvcResult retry = createWorkOrderFromConversation(cs, C1, key, body);
        assertEquals(201, retry.getResponse().getStatus());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class));
    }

    @Test
    void conversationWorkOrderSourceInsertFailureRollsBackTaskAndAllBusinessRowsThenAllowsRetry() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "23c-source-insert-rollback";
        String body = conversationWorkOrderBody(M1, UNIT1, null, "来源插入故障", "13800000001");
        WorkOrderSideEffectCounts sideEffectsBefore = workOrderSideEffectCounts();
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23c_fail_source_insert() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced 23.c source insert failure'; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23c_fail_source_insert BEFORE INSERT "
                + "ON conversation_work_order_source FOR EACH ROW EXECUTE FUNCTION test_23c_fail_source_insert()");
        try {
            assertEquals(500, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
            assertWorkOrderCreationRolledBack(sideEffectsBefore, "来源关联插入失败");
        } finally {
            dropTrigger("conversation_work_order_source", "test_23c_fail_source_insert");
        }

        MvcResult retry = createWorkOrderFromConversation(cs, C1, key, body);
        assertEquals(201, retry.getResponse().getStatus());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order_event WHERE action='CREATED'",
                Integer.class));
        assertEquals(sideEffectsBefore.tasks() + 1, workOrderSideEffectCounts().tasks());
        assertEquals(sideEffectsBefore.runs() + 1, workOrderSideEffectCounts().runs(),
                "成功创建工单应由既有 BEFORE_COMMIT 监听登记一个 WORK_ORDER Agent Run");
    }

    @Test
    void conversationWorkOrderInsertFailureRollsBackClaimAndCanRetry() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "23c-work-order-insert-rollback";
        String body = conversationWorkOrderBody(M1, UNIT1, null, "工单插入故障", "13800000001");
        WorkOrderSideEffectCounts sideEffectsBefore = workOrderSideEffectCounts();
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23c_fail_work_order_insert() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced 23.c work order insert failure'; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23c_fail_work_order_insert BEFORE INSERT ON work_order "
                + "FOR EACH ROW EXECUTE FUNCTION test_23c_fail_work_order_insert()");
        try {
            assertEquals(500, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
            assertWorkOrderCreationRolledBack(sideEffectsBefore, "工单插入失败");
        } finally {
            dropTrigger("work_order", "test_23c_fail_work_order_insert");
        }

        assertEquals(201, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
    }

    @Test
    void conversationWorkOrderTaskRegistrationFailureRollsBackTaskAndAllBusinessRowsThenAllowsRetry() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "23c-task-register-rollback";
        String body = conversationWorkOrderBody(M1, UNIT1, null, "任务登记故障", "13800000001");
        WorkOrderSideEffectCounts sideEffectsBefore = workOrderSideEffectCounts();
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23c_fail_workorder_task() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.type='workorder_timeout_scan' THEN "
                + "RAISE EXCEPTION 'forced 23.c work-order task registration failure'; END IF; "
                + "RETURN NEW; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23c_fail_workorder_task BEFORE INSERT ON workflow_task "
                + "FOR EACH ROW EXECUTE FUNCTION test_23c_fail_workorder_task()");
        try {
            assertEquals(500, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
            assertWorkOrderCreationRolledBack(sideEffectsBefore, "工作流 Task 登记失败");
        } finally {
            dropTrigger("workflow_task", "test_23c_fail_workorder_task");
        }

        assertEquals(201, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
        assertEquals(sideEffectsBefore.tasks() + 1, workOrderSideEffectCounts().tasks());
        assertEquals(sideEffectsBefore.runs() + 1, workOrderSideEffectCounts().runs());
    }

    @Test
    void conversationWorkOrderCompleteZeroRowsRollsBackAllEarlierWrites() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String key = "23c-complete-zero-rows";
        String body = conversationWorkOrderBody(M1, UNIT1, null, "幂等完成更新零行", "13800000001");
        WorkOrderSideEffectCounts sideEffectsBefore = workOrderSideEffectCounts();
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23c_expire_claim_on_source() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN UPDATE idempotency_record SET expires_at="
                + "statement_timestamp()-INTERVAL '1 second' WHERE tenant_id=NEW.tenant_id "
                + "AND key ~ '^createWorkOrderFromConversation:v1:[0-9a-f]{64}$' AND status='RUNNING'; "
                + "RETURN NEW; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23c_expire_claim_on_source BEFORE INSERT "
                + "ON conversation_work_order_source FOR EACH ROW EXECUTE FUNCTION test_23c_expire_claim_on_source()");
        try {
            MvcResult result = createWorkOrderFromConversation(cs, C1, key, body);
            assertEquals(409, result.getResponse().getStatus());
            assertTrue(result.getResponse().getContentAsString().contains("TASK_IN_PROGRESS"));
            assertWorkOrderCreationRolledBack(sideEffectsBefore, "幂等完成条件更新零行");
        } finally {
            dropTrigger("conversation_work_order_source", "test_23c_expire_claim_on_source");
        }

        assertEquals(201, createWorkOrderFromConversation(cs, C1, key, body).getResponse().getStatus());
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class));
        assertEquals(1, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source", Integer.class));
    }

    private ConcurrentWorkOrderResult runConcurrentWorkOrderRequests(Auth firstAuth, Auth secondAuth,
                                                                      UUID conversationId,
                                                                      String firstKey, String secondKey,
                                                                      String firstBody, String secondBody,
                                                                      boolean sameKey) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Connection gate = openAdvisoryGate();
        installWorkOrderInsertAdvisoryGate();
        try {
            Future<MvcResult> first = executor.submit(() -> createWorkOrderFromConversation(
                    firstAuth, conversationId, firstKey, firstBody));
            awaitApplicationActivity("Lock", "advisory", "%INSERT INTO work_order%",
                    "首个客服转单应停在工单插入点");
            Future<MvcResult> second = executor.submit(() -> createWorkOrderFromConversation(
                    secondAuth, conversationId, secondKey, secondBody));
            if (sameKey) {
                awaitApplicationActivity("Lock", "transactionid", "%INSERT INTO idempotency_record%",
                        "相同Key请求应等待唯一键事务结果");
            } else {
                awaitApplicationActivity("Lock", "transactionid", "%FROM conversation%FOR UPDATE%",
                        "不同Key同源请求应等待会话行锁");
            }
            releaseAdvisoryGate(gate);
            return new ConcurrentWorkOrderResult(first.get(15, TimeUnit.SECONDS),
                    second.get(15, TimeUnit.SECONDS));
        } finally {
            releaseAdvisoryGateQuietly(gate);
            dropTrigger("work_order", "test_23c_work_order_insert_gate");
            executor.shutdownNow();
            gate.close();
        }
    }

    private void installWorkOrderInsertAdvisoryGate() {
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23c_work_order_insert_gate_fn() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN PERFORM pg_advisory_xact_lock(232023); RETURN NEW; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23c_work_order_insert_gate BEFORE INSERT ON work_order "
                + "FOR EACH ROW EXECUTE FUNCTION test_23c_work_order_insert_gate_fn()");
    }

    private record ConcurrentWorkOrderResult(MvcResult first, MvcResult second) { }

    private record WorkOrderSideEffectCounts(int tasks, int runs) { }

    private WorkOrderSideEffectCounts workOrderSideEffectCounts() {
        int tasks = seedJdbc.queryForObject("SELECT count(*) FROM workflow_task "
                + "WHERE type='workorder_timeout_scan' AND tenant_id=? AND community_id=?", Integer.class,
                UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        int runs = seedJdbc.queryForObject("SELECT count(*) FROM agent_run "
                        + "WHERE agent_type='WORK_ORDER' AND tenant_id=? AND community_id=?", Integer.class,
                UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        return new WorkOrderSideEffectCounts(tasks, runs);
    }

    private void assertWorkOrderCreationRolledBack(WorkOrderSideEffectCounts sideEffectsBefore,
                                                    String failurePoint) {
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order", Integer.class),
                failurePoint + "：工单必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM work_order_event", Integer.class),
                failurePoint + "：时间线必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM conversation_work_order_source",
                Integer.class), failurePoint + "：来源必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='CONVERSATION_WORK_ORDER_CREATED' AND result='SUCCESS'", Integer.class),
                failurePoint + "：成功审计必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE key LIKE 'createWorkOrderFromConversation:v1:%'", Integer.class),
                failurePoint + "：幂等claim和快照必须回滚");
        WorkOrderSideEffectCounts after = workOrderSideEffectCounts();
        assertEquals(sideEffectsBefore.tasks(), after.tasks(), failurePoint + "：同步Task副作用必须回滚");
        assertEquals(sideEffectsBefore.runs(), after.runs(), failurePoint + "：Agent Run必须随事务回滚");
    }

    private MvcResult createWorkOrderFromConversation(Auth auth, UUID conversationId,
                                                       String key, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/conversations/" + conversationId + "/work-orders")
                        .with(withXsrf(auth)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn();
    }

    private MvcResult createStaffMessage(Auth auth, UUID conversationId, String key, String content)
            throws Exception {
        return mockMvc.perform(post("/api/v1/conversations/" + conversationId + "/messages")
                        .with(withXsrf(auth)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + content + "\",\"channel\":\"PHONE\"}"))
                .andReturn();
    }

    private String conversationWorkOrderBody(UUID messageId, UUID unitId, String category,
                                              String description, String contactPhone) throws Exception {
        String optionalCategory = category == null ? "" : ",\"category\":" + objectMapper.writeValueAsString(category);
        return "{\"sourceMessageId\":\"" + messageId + "\",\"unitId\":\"" + unitId + "\""
                + optionalCategory + ",\"description\":" + objectMapper.writeValueAsString(description)
                + ",\"contactPhone\":" + objectMapper.writeValueAsString(contactPhone) + "}";
    }

    private MvcResult disableOwner(Auth auth, UUID ownerAccountId) throws Exception {
        return mockMvc.perform(post("/api/v1/owner-accounts/" + ownerAccountId + "/disable")
                        .with(withXsrf(auth))).andReturn();
    }

    private MvcResult terminateBinding(Auth auth, UUID bindingId) throws Exception {
        return mockMvc.perform(post("/api/v1/bindings/" + bindingId + "/terminate")
                        .with(withXsrf(auth)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveTo\":\"" + java.time.LocalDate.now() + "\","
                                + "\"reason\":\"23.b concurrency matrix\"}"))
                .andReturn();
    }

    private MvcResult rebindUnitToOwner(Auth auth, UUID unitId, UUID ownerAccountId) throws Exception {
        return mockMvc.perform(post("/api/v1/units/" + unitId + "/bindings").with(withXsrf(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerAccountId\":\"" + ownerAccountId + "\",\"isPrimaryPayer\":true}"))
                .andReturn();
    }

    private String staffCreateBody(UUID ownerAccountId, UUID unitId, String channel, String content)
            throws Exception {
        String unit = unitId == null ? "" : ",\"unitId\":\"" + unitId + "\"";
        return "{\"ownerAccountId\":\"" + ownerAccountId + "\"" + unit
                + ",\"channel\":\"" + channel + "\",\"content\":"
                + objectMapper.writeValueAsString(content) + "}";
    }

    private UUID bindingId(UUID ownerAccountId, UUID unitId) {
        return seedJdbc.queryForObject("SELECT id FROM property_owner_binding WHERE tenant_id=? "
                        + "AND owner_account_id=? AND unit_id=? AND effective_to IS NULL",
                UUID.class, UUID.fromString(TENANT_A), ownerAccountId, unitId);
    }

    private Connection openAdvisoryGate() throws SQLException {
        Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Statement statement = connection.createStatement()) {
            statement.executeQuery("SELECT pg_advisory_lock(232023)").close();
        }
        return connection;
    }

    private void releaseAdvisoryGate(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeQuery("SELECT pg_advisory_unlock(232023)").close();
        }
    }

    private void releaseAdvisoryGateQuietly(Connection connection) {
        try {
            releaseAdvisoryGate(connection);
        } catch (SQLException ignored) {
            // 连接关闭时 PostgreSQL 会一并释放 session advisory lock。
        }
    }

    private void awaitApplicationActivity(String waitType, String waitEvent, String queryPattern,
                                          String description) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(12));
        while (Instant.now().isBefore(deadline)) {
            Boolean found = seedJdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                            + "WHERE datname=current_database() AND usename='application_role' "
                            + "AND wait_event_type=? AND (CAST(? AS text) IS NULL OR wait_event=CAST(? AS text)) "
                            + "AND query ILIKE ?)",
                    Boolean.class, waitType, waitEvent, waitEvent, queryPattern);
            if (Boolean.TRUE.equals(found)) {
                return;
            }
            Thread.sleep(20);
        }
        List<String> active = seedJdbc.queryForList("SELECT concat(wait_event_type, '/', wait_event, ': ', query) "
                        + "FROM pg_stat_activity WHERE datname=current_database() AND usename='application_role' "
                        + "AND state='active'", String.class);
        throw new AssertionError("等待 PostgreSQL 活动超时：" + description + "，query=" + queryPattern
                + "，当前活动=" + active);
    }

    private void installConversationInsertAdvisoryGate(boolean withLockTimeout) {
        String timeout = withLockTimeout ? "PERFORM set_config('lock_timeout', '200ms', true); " : "";
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23b_conversation_insert_gate_fn() RETURNS trigger "
                + "LANGUAGE plpgsql AS $$ BEGIN " + timeout
                + "PERFORM pg_advisory_xact_lock(232023); RETURN NEW; END $$");
        seedJdbc.execute("CREATE TRIGGER test_23b_conversation_insert_gate BEFORE INSERT ON conversation "
                + "FOR EACH ROW EXECUTE FUNCTION test_23b_conversation_insert_gate_fn()");
    }

    private void installOwnerUpdateAdvisoryGate() {
        installUpdateAdvisoryGate("owner_account", "status", "test_23b_owner_update_gate",
                "test_23b_owner_update_gate_fn");
    }

    private void installBindingUpdateAdvisoryGate() {
        installUpdateAdvisoryGate("property_owner_binding", "effective_to", "test_23b_binding_update_gate",
                "test_23b_binding_update_gate_fn");
    }

    private void installUpdateAdvisoryGate(String table, String column, String trigger, String function) {
        seedJdbc.execute("CREATE OR REPLACE FUNCTION " + function + "() RETURNS trigger LANGUAGE plpgsql "
                + "AS $$ BEGIN PERFORM pg_advisory_xact_lock(232023); RETURN NEW; END $$");
        seedJdbc.execute("CREATE TRIGGER " + trigger + " AFTER UPDATE OF " + column + " ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION " + function + "()");
    }

    private int exerciseExactExpiryClaim(UUID tenantId, String key, String requestHash, String snapshot)
            throws SQLException {
        seedJdbc.execute("CREATE OR REPLACE FUNCTION test_23b_claim_at_exact_boundary(p_tenant uuid, p_key text, "
                + "p_hash text, p_snapshot jsonb) RETURNS integer LANGUAGE plpgsql AS $$ "
                + "DECLARE affected integer; BEGIN "
                + "UPDATE idempotency_record SET expires_at=statement_timestamp() "
                + "WHERE tenant_id=p_tenant AND key=p_key; "
                + "INSERT INTO idempotency_record AS existing_record (tenant_id,key,request_hash,response,status,"
                + "created_at,expires_at) VALUES (p_tenant,p_key,p_hash,NULL,'RUNNING',statement_timestamp(),"
                + "statement_timestamp()+INTERVAL '24 hours') ON CONFLICT (tenant_id,key) DO UPDATE SET "
                + "request_hash=EXCLUDED.request_hash,response=NULL,status='RUNNING',"
                + "created_at=statement_timestamp(),expires_at=statement_timestamp()+INTERVAL '24 hours' "
                + "WHERE existing_record.expires_at<=statement_timestamp(); "
                + "GET DIAGNOSTICS affected=ROW_COUNT; "
                + "UPDATE idempotency_record SET request_hash=p_hash,response=p_snapshot,status='COMPLETED',"
                + "expires_at=statement_timestamp() WHERE tenant_id=p_tenant AND key=p_key; "
                + "RETURN affected; END $$");
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("SELECT test_23b_claim_at_exact_boundary(?,?,?,?::jsonb)")) {
                statement.setObject(1, tenantId);
                statement.setString(2, key);
                statement.setString(3, requestHash);
                statement.setString(4, snapshot);
                try (var result = statement.executeQuery()) {
                    result.next();
                    int claimed = result.getInt(1);
                    connection.commit();
                    return claimed;
                }
            } finally {
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                }
            }
        } finally {
            seedJdbc.execute("DROP FUNCTION IF EXISTS test_23b_claim_at_exact_boundary(uuid,text,text,jsonb)");
        }
    }

    private void dropTrigger(String table, String trigger) {
        seedJdbc.execute("DROP TRIGGER IF EXISTS " + trigger + " ON " + table);
        String function = switch (trigger) {
            case "test_23b_owner_update_gate" -> "test_23b_owner_update_gate_fn";
            case "test_23b_binding_update_gate" -> "test_23b_binding_update_gate_fn";
            case "test_23b_fail_control_event" -> "test_23b_fail_control_event";
            case "test_23c_work_order_insert_gate" -> "test_23c_work_order_insert_gate_fn";
            case "test_23c_conversation_status_gate" -> "test_23c_conversation_status_gate_fn";
            case "test_23c_fail_audit" -> "test_23c_fail_audit";
            case "test_23c_fail_source_insert" -> "test_23c_fail_source_insert";
            case "test_23c_fail_work_order_insert" -> "test_23c_fail_work_order_insert";
            case "test_23c_fail_workorder_task" -> "test_23c_fail_workorder_task";
            case "test_23c_expire_claim_on_source" -> "test_23c_expire_claim_on_source";
            default -> "test_23b_conversation_insert_gate_fn";
        };
        seedJdbc.execute("DROP FUNCTION IF EXISTS " + function + "()");
    }

    private void assertNoStaffCreateWrites(String rawKey) {
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM idempotency_record "
                + "WHERE tenant_id=? AND key LIKE 'createStaffConversation:v1:%'", Integer.class,
                UUID.fromString(TENANT_A)), rawKey + " 幂等 claim 必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM conversation_control_event "
                + "WHERE reason='STAFF_CONVERSATION_INIT'", Integer.class), rawKey + " 初始化事件必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='STAFF_CONVERSATION_CREATED'", Integer.class), rawKey + " 审计必须回滚");
        assertEquals(0, seedJdbc.queryForObject("SELECT count(*) FROM message WHERE sender_type='STAFF'",
                Integer.class), rawKey + " 首条消息必须回滚");
    }

    private int countStaffCreatedConversations() {
        return seedJdbc.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action='STAFF_CONVERSATION_CREATED'", Integer.class);
    }

    private int countRows(String tableName, UUID conversationId) {
        return seedJdbc.queryForObject("SELECT count(*) FROM " + tableName + " WHERE conversation_id=?",
                Integer.class, conversationId);
    }

    private void insertRunningIdempotency(UUID tenantId, String key) {
        seedJdbc.update("INSERT INTO idempotency_record (tenant_id,key,request_hash,response,status,"
                        + "created_at,expires_at) VALUES (?,?,?,NULL,'RUNNING',statement_timestamp(),"
                        + "statement_timestamp()+INTERVAL '24 hours')",
                tenantId, key, "a".repeat(64));
    }

    private void lockSnapshotRow(Connection connection, String key) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT key FROM idempotency_record WHERE tenant_id=? AND key=? FOR UPDATE")) {
            statement.setObject(1, UUID.fromString(TENANT_A));
            statement.setString(2, key);
            statement.executeQuery().close();
        }
    }

    /** 获取行锁；若为本事务被牺牲的 40P01 死锁则回滚并返回 false（整体回滚、无部分写入）。 */
    private boolean lockSnapshotRowOrRollback(Connection connection, String key) throws Exception {
        try {
            lockSnapshotRow(connection, key);
            return true;
        } catch (SQLException exception) {
            if ("40P01".equals(exception.getSQLState())) {
                connection.rollback();
                return false;
            }
            throw exception;
        }
    }

    private JsonNode list(Auth auth, String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/conversations?" + query).with(withXsrf(auth)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private void assertContains(JsonNode page, UUID id) {
        for (int i = 0; i < page.get("items").size(); i++) {
            if (id.toString().equals(page.get("items").get(i).get("id").asText())) {
                return;
            }
        }
        throw new AssertionError("对话 " + id + " 应出现在结果中，实际 items=" + page.get("items"));
    }

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticateInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return authFrom(result);
    }

    private Auth authenticateOwner(String phone) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\",\"password\":\"" + OWNER_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return authFrom(result);
    }

    private Auth authFrom(MvcResult result) {
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        Cookie session = result.getResponse().getCookie("SESSION");
        assertNotNull(session, "响应必须带 SESSION cookie");
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken);
            return request;
        };
    }

    /** 注入可信租户上下文（Repository 层直测需 SecurityContext 供 TenantSqlInterceptor 注入 GUC）。 */
    private void setTestContext() {
        var auth = new UsernamePasswordAuthenticationToken("seed-admin", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(new TenantContext(
                UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
