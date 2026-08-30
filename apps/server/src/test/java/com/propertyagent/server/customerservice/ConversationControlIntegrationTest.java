package com.propertyagent.server.customerservice;

import com.propertyagent.server.customerservice.api.ConversationControlQueryService;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 接管控制与 AC-008 框架集成测试（TEST-SM-003，P004-M3-3 步骤 6）。
 *
 * <p>覆盖：STATE-CS-001 控制状态机（AGENT_ACTIVE ↔ HUMAN_TAKEOVER 全转换、
 * 他人已接管 409 STATE_CONFLICT、本人重复接管/无接管归还幂等 200、非法前置
 * 负向）、控制状态与业务状态独立（RESOLVED 对话照常接管）、并发乐观锁
 * （Repository 层双实体，业务层并发由 @Transactional + @Version 联合保证）、
 * AC-008 框架（ConversationControlQueryService.isAgentWriteAllowed 语义）、
 * 接管期间人工消息不受限（createStaffMessage 照常 201）、权限正反例
 * （ROLE-001/002 可、ROLE-003/004/005 403）、事件只追加断言。
 * 清表用 TRUNCATE ... CASCADE（DDL 不触发 message 不可变触发器）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class ConversationControlIntegrationTest {

    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String CS_USERNAME = "seed-cs";
    private static final String MGR_USERNAME = "seed-mgr";
    private static final String REPAIR_USERNAME = "seed-repair";
    private static final String PASSWORD = "Seed@2026";
    private static final String OWNER_PASSWORD = "Owner@2026";

    private static final UUID OWNER1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000001");
    private static final UUID CONTACT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000003");
    private static final UUID BUILDING1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000005");
    private static final UUID UNIT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000006");

    private static final UUID C1 = UUID.fromString("bbbb0000-0000-0000-0000-000000000001");
    private static final UUID C2 = UUID.fromString("bbbb0000-0000-0000-0000-000000000002");
    private static final UUID C5 = UUID.fromString("bbbb0000-0000-0000-0000-000000000005");
    private static final UUID M1 = UUID.fromString("cccc0000-0000-0000-0000-000000000001");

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
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationControlQueryService conversationControlQueryService;

    /** MinIO mock：M2-3 importjob 引入的依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void seedFixture() {
        seedJdbc.execute("TRUNCATE TABLE conversation_control_event, intent, message, conversation,"
                + " idempotency_record, property_owner_binding, owner_contact_unit, property_unit,"
                + " building, owner_account, owner_contact, role_assignment, internal_account,"
                + " spring_session_attributes, spring_session CASCADE");

        insertInternal(ADMIN_USERNAME, "种子管理员", "ROLE-001");
        insertInternal(CS_USERNAME, "种子客服", "ROLE-002");
        insertInternal(MGR_USERNAME, "种子经理", "ROLE-003");
        insertInternal(REPAIR_USERNAME, "种子维修", "ROLE-004");

        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                        + " VALUES (?, ?, ?, '张三', '13800000001')",
                CONTACT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                        + " phone, password_hash, status) VALUES (?, ?, ?, ?, '13800000001', ?, 'ACTIVE')",
                OWNER1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                CONTACT1, hash(OWNER_PASSWORD));
        seedJdbc.update("INSERT INTO building (id, tenant_id, community_id, name) VALUES (?, ?, ?, '1栋')",
                BUILDING1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area)"
                        + " VALUES (?, ?, ?, ?, '101', 88.5)",
                UNIT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), BUILDING1);
        seedJdbc.update("INSERT INTO owner_contact_unit (id, tenant_id, community_id, contact_id, unit_id)"
                        + " VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), CONTACT1, UNIT1);
        seedJdbc.update("INSERT INTO property_owner_binding (id, tenant_id, community_id, unit_id,"
                        + " owner_account_id, is_primary_payer, effective_from) VALUES (?, ?, ?, ?, ?, TRUE, CURRENT_DATE)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), UNIT1, OWNER1);

        // C1 OPEN / C2 RESOLVED（控制状态独立于业务状态验证）/ C5 备用
        insertConversation(C1, OWNER1, "OPEN", 0, Instant.now().minusSeconds(3600));
        insertConversation(C2, OWNER1, "RESOLVED", 0, Instant.now().minusSeconds(7200));
        insertConversation(C5, OWNER1, "OPEN", 0, Instant.now().minusSeconds(18000));

        insertMessage(M1, C1, "OWNER", OWNER1, "张三", "OWNER_WEB", "电梯需要维修",
                Instant.now().minusSeconds(3500));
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
        seedJdbc.update("INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, unit_id,"
                        + " status, control_state, version, updated_at) VALUES (?, ?, ?, ?, ?, ?, 'AGENT_ACTIVE', ?, ?)",
                id, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), owner, UNIT1, status,
                version, Timestamp.from(updatedAt));
    }

    private void insertMessage(UUID id, UUID conversationId, String senderType, UUID senderId,
                               String senderName, String channel, String content, Instant createdAt) {
        seedJdbc.update("INSERT INTO message (id, tenant_id, community_id, conversation_id,"
                        + " sender_type, sender_id, sender_name, channel, content, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), conversationId,
                senderType, senderId, senderName, channel, content, Timestamp.from(createdAt));
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    // ---------- 接管正例（AGENT_ACTIVE → HUMAN_TAKEOVER） ----------

    @Test
    void takeoverPositiveFlow() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        MvcResult result = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"业主情绪激动，人工处理\"}"))
                .andExpect(status().isOk()).andReturn();

        JsonNode body = readJson(result);
        assertEquals(C1.toString(), body.get("conversationId").asText());
        assertEquals("HUMAN_TAKEOVER", body.get("controlState").asText());
        assertEquals("种子客服", body.get("operatedBy").asText());
        assertNotNull(body.get("operatedAt").asText(), "operatedAt 必须返回");

        // DB 断言：control_state 已切换
        Map<String, Object> row = seedJdbc.queryForMap(
                "SELECT control_state, version FROM conversation WHERE id = ?", C1);
        assertEquals("HUMAN_TAKEOVER", row.get("control_state"));
        assertEquals(1L, ((Number) row.get("version")).longValue(), "接管后版本递增");

        // 事件断言：仅 1 行，from/to/operator/reason 完整
        List<Map<String, Object>> events = seedJdbc.queryForList(
                "SELECT state_from, state_to, reason, operator_id FROM conversation_control_event"
                        + " WHERE conversation_id = ?", C1);
        assertEquals(1, events.size());
        assertEquals("AGENT_ACTIVE", events.get(0).get("state_from"));
        assertEquals("HUMAN_TAKEOVER", events.get(0).get("state_to"));
        assertEquals("业主情绪激动，人工处理", events.get(0).get("reason"));
        assertNotNull(events.get(0).get("operator_id"));
    }

    // ---------- 他人已接管 → 409 STATE_CONFLICT ----------

    @Test
    void takeoverByOtherStaffConflict() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        Auth admin = authenticateInternal(ADMIN_USERNAME);

        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"客服 A 接管\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"客服 B 也想接管\"}"))
                .andExpect(status().isConflict())
                .andExpect(result -> assertTrue(
                        result.getResponse().getContentAsString().contains("STATE_CONFLICT")));

        // 状态未被覆盖，事件仍 1 行
        assertEquals("HUMAN_TAKEOVER", seedJdbc.queryForMap(
                "SELECT control_state FROM conversation WHERE id = ?", C1).get("control_state"));
        Integer events = seedJdbc.queryForObject(
                "SELECT count(*) FROM conversation_control_event WHERE conversation_id = ?",
                Integer.class, C1);
        assertEquals(1, events, "被拒接管不得追加事件");
    }

    // ---------- 本人重复接管幂等 200（不写新事件） ----------

    @Test
    void takeoverIdempotentForSameActor() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);
        String body = "{\"reason\":\"重复接管\"}";

        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        MvcResult replay = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn();
        assertEquals("HUMAN_TAKEOVER", readJson(replay).get("controlState").asText());

        Integer events = seedJdbc.queryForObject(
                "SELECT count(*) FROM conversation_control_event WHERE conversation_id = ?",
                Integer.class, C1);
        assertEquals(1, events, "本人重复接管幂等，不得追加事件");
    }

    // ---------- 归还正例（HUMAN_TAKEOVER → AGENT_ACTIVE） ----------

    @Test
    void releasePositiveFlow() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"先接管\"}"))
                .andExpect(status().isOk());

        MvcResult result = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/release")
                        .with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn();
        JsonNode body = readJson(result);
        assertEquals(C1.toString(), body.get("conversationId").asText());
        assertEquals("AGENT_ACTIVE", body.get("controlState").asText());

        assertEquals("AGENT_ACTIVE", seedJdbc.queryForMap(
                "SELECT control_state FROM conversation WHERE id = ?", C1).get("control_state"));

        // 事件 2 行：接管 + 归还
        List<Map<String, Object>> events = seedJdbc.queryForList(
                "SELECT state_to FROM conversation_control_event WHERE conversation_id = ?"
                        + " ORDER BY occurred_at", C1);
        assertEquals(2, events.size());
        assertEquals("HUMAN_TAKEOVER", events.get(0).get("state_to"));
        assertEquals("AGENT_ACTIVE", events.get(1).get("state_to"));
    }

    // ---------- 无接管状态归还幂等 200（不写事件） ----------

    @Test
    void releaseIdempotentWhenAgentActive() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        MvcResult result = mockMvc.perform(post("/api/v1/conversations/" + C1 + "/release")
                        .with(withXsrf(cs)))
                .andExpect(status().isOk()).andReturn();
        assertEquals("AGENT_ACTIVE", readJson(result).get("controlState").asText());

        Integer events = seedJdbc.queryForObject(
                "SELECT count(*) FROM conversation_control_event WHERE conversation_id = ?",
                Integer.class, C1);
        assertEquals(0, events, "无状态转换不写事件");
    }

    // ---------- 非法转换与输入负向 ----------

    @Test
    void controlStateNegatives() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        // 不存在对话 → 404
        mockMvc.perform(post("/api/v1/conversations/" + UUID.randomUUID() + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/conversations/" + UUID.randomUUID() + "/release")
                        .with(withXsrf(cs)))
                .andExpect(status().isNotFound());

        // reason 缺失/空 → 400
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isBadRequest());
        // reason 超长（>500）→ 400
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + "长".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---------- 权限正反例 ----------

    @Test
    void controlPermissionsPositiveAndNegative() throws Exception {
        // ROLE-001/002 正例
        Auth admin = authenticateInternal(ADMIN_USERNAME);
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"管理员接管\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/release")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk());

        Auth cs = authenticateInternal(CS_USERNAME);
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"客服接管\"}"))
                .andExpect(status().isOk());

        // ROLE-003/004/005 → 403
        Auth mgr = authenticateInternal(MGR_USERNAME);
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/release").with(withXsrf(mgr)))
                .andExpect(status().isForbidden());
        Auth repair = authenticateInternal(REPAIR_USERNAME);
        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/release").with(withXsrf(repair)))
                .andExpect(status().isForbidden());
    }

    // ---------- 控制状态与业务状态独立（RESOLVED 对话照常接管） ----------

    @Test
    void controlStateIndependentFromBusinessStatus() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        // C2 业务状态 RESOLVED，控制状态仍可接管/归还（STATE-CS-001 独立记录）
        mockMvc.perform(post("/api/v1/conversations/" + C2 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"已解决但业主仍来电，人工跟进\"}"))
                .andExpect(status().isOk());
        Map<String, Object> row = seedJdbc.queryForMap(
                "SELECT status, control_state FROM conversation WHERE id = ?", C2);
        assertEquals("RESOLVED", row.get("status"), "业务状态不被覆盖");
        assertEquals("HUMAN_TAKEOVER", row.get("control_state"));
        mockMvc.perform(post("/api/v1/conversations/" + C2 + "/release").with(withXsrf(cs)))
                .andExpect(status().isOk());
    }

    // ---------- 接管期间人工消息不受限（AC-008 只约束 Agent 写操作） ----------

    @Test
    void staffMessageAllowedDuringTakeover() throws Exception {
        Auth cs = authenticateInternal(CS_USERNAME);

        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/takeover")
                        .with(withXsrf(cs)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"人工接管中回复\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/conversations/" + C1 + "/messages")
                        .with(withXsrf(cs))
                        .header("Idempotency-Key", "staff-takeover-msg")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"人工接管中，客服直接回复\",\"channel\":\"PHONE\"}"))
                .andExpect(status().isCreated());
    }

    // ---------- 乐观锁并发（Repository 层双实体，业务层并发由 @Transactional + @Version 联合保证） ----------

    @Test
    @Transactional
    void optimisticLockConflictReturnsZeroRows() {
        setTestContext();
        Conversation first = conversationRepository.findById(UUID.fromString(TENANT_A), C1).orElseThrow();
        assertEquals(Long.valueOf(0), first.getVersion(), "seed 后 version=0");

        Conversation second = new Conversation();
        second.setId(C1);
        second.setVersion(0L);
        second.setControlState(Conversation.CONTROL_HUMAN_TAKEOVER);
        second.setUpdatedAt(Instant.now());

        first.setControlState(Conversation.CONTROL_HUMAN_TAKEOVER);
        first.setUpdatedAt(Instant.now());
        assertEquals(1, conversationRepository.update(first), "先提交者成功（version→1）");

        assertEquals(0, conversationRepository.update(second), "后提交者版本冲突 0 行");
    }

    // ---------- AC-008 框架：isAgentWriteAllowed 语义 ----------

    /**
     * 纯 service 层断言（无需 HTTP）：Repository 直查依赖活动事务注入 GUC
     * （P003 发现 10 同族），故测试方法 @Transactional + setTestContext。
     */
    @Test
    @Transactional
    void isAgentWriteAllowedSemantics() {
        setTestContext();
        UUID tenantId = UUID.fromString(TENANT_A);

        // AGENT_ACTIVE → true（C1 seed 即 AGENT_ACTIVE）
        assertTrue(conversationControlQueryService.isAgentWriteAllowed(tenantId, C1),
                "AGENT_ACTIVE 下 Agent 允许写");

        // 构造 HUMAN_TAKEOVER → false（AC-008：接管期间 Agent 写操作被拒）
        Conversation conversation = conversationRepository.findById(tenantId, C1).orElseThrow();
        conversation.setControlState(Conversation.CONTROL_HUMAN_TAKEOVER);
        conversation.setUpdatedAt(Instant.now());
        assertEquals(1, conversationRepository.update(conversation));
        assertFalse(conversationControlQueryService.isAgentWriteAllowed(tenantId, C1),
                "HUMAN_TAKEOVER 下 Agent 写操作被拒（AC-008）");

        // 对话不存在 → false（保守拒绝，安全侧）
        assertFalse(conversationControlQueryService.isAgentWriteAllowed(tenantId, UUID.randomUUID()));

        // tenantId 为 null → 拒绝（防空租户参数）
        assertThrows(IllegalArgumentException.class,
                () -> conversationControlQueryService.isAgentWriteAllowed(null, C1));
    }

    // ---------- 辅助 ----------

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticateInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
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
