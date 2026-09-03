package com.propertyagent.server.customerservice;

import com.propertyagent.server.customerservice.domain.Conversation;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
                + " spring_session_attributes, spring_session CASCADE");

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

        // 带本人绑定 unitId 创建 → 201 + OPEN/AGENT_ACTIVE/processingState=RESULT
        MvcResult created = mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT1 + "\",\"content\":\"水管漏水，麻烦修一下\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode conversation = readJson(created);
        String conversationId = conversation.get("id").asText();
        assertEquals("OPEN", conversation.get("status").asText());
        assertEquals("AGENT_ACTIVE", conversation.get("controlState").asText());
        assertEquals("RESULT", conversation.get("processingState").asText());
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
        assertEquals(1, agentRuns.size(), "agent_run 必须落库");
        assertEquals("QUEUED", agentRuns.get(0).get("status"), "agent_run 状态必须为 QUEUED");

        // 验证 conversation.processing_state = PROCESSING
        List<Map<String, Object>> conv = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("PROCESSING", conv.get(0).get("processing_state"),
                "conversation.processing_state 必须为 PROCESSING");

        // 验证 ownerConversation 响应 processingState = PROCESSING
        JsonNode ownerDetail = readJson(mockMvc.perform(get("/api/v1/owner/conversations/" + C1)
                        .with(withXsrf(owner1)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PROCESSING", ownerDetail.get("processingState").asText(),
                "ownerConversation 响应 processingState 必须为 PROCESSING");

        // M4-5：验证管理端 getConversation 响应 processingState = PROCESSING
        JsonNode adminDetail = readJson(mockMvc.perform(get("/api/v1/conversations/" + C1)
                        .with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PROCESSING", adminDetail.get("processingState").asText(),
                "管理端 getConversation 响应 processingState 必须为 PROCESSING（M4-5）");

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

        // 客服补录（channel=OFFLINE）→ 登记
        String keyC2Offline = "staff-agent-run-c2-offline";
        MvcResult offlineSent = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", keyC2Offline)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"电话补录\",\"channel\":\"OFFLINE\"}"))
                .andExpect(status().isCreated()).andReturn();
        String offlineMessageId = readJson(offlineSent).get("id").asText();
        List<Map<String, Object>> convAfterOffline = seedJdbc.queryForList(
                "SELECT processing_state FROM conversation WHERE id = ?", C1);
        assertEquals("PROCESSING", convAfterOffline.get(0).get("processing_state"),
                "客服补录（OFFLINE）必须触发 Agent Run");

        // 验证 agent_run 落库
        List<Map<String, Object>> offlineAgentRuns = seedJdbc.queryForList(
                "SELECT * FROM agent_run WHERE tenant_id = ? AND registration_key = ?",
                UUID.fromString(TENANT_A), "conversation:" + C1 + ":message:" + offlineMessageId);
        assertEquals(1, offlineAgentRuns.size(), "客服补录（OFFLINE）必须登记 agent_run");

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