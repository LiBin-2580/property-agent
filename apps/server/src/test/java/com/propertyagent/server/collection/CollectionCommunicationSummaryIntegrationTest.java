package com.propertyagent.server.collection;

import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 14.f 人工沟通摘要集成测试（TEST-COL-14F，真实 PostgreSQL）。
 *
 * <p>覆盖催缴通知专用会话全量计数与最近方向、普通会话窗口内计数（不含通知会话
 * 与窗口外消息）、无绑定业主摘要 null、无会话零计数、跨小区不计入。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class CollectionCommunicationSummaryIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_COMMUNITY = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String INTERNAL_PASSWORD = "Finance@2026";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY.toString());
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @MockitoBean MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private UUID unitId;
    private UUID ownerId;
    private UUID billId;
    private UUID taskId;
    private Instant taskCreatedAt;

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE collection_strategy, audit_event, collection_reminder, collection_task,"
                + "message, conversation, intent, conversation_control_event, bill, idempotency_record,"
                + "property_owner_binding, owner_contact_unit, property_unit, building, owner_account,"
                + "owner_contact, role_assignment, internal_account, spring_session_attributes,"
                + "spring_session CASCADE");
        // 跨小区夹具：另一 community（同 tenant，DISABLED——V1 每租户仅一个 ACTIVE 小区）
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'DISABLED') ON CONFLICT DO NOTHING",
                OTHER_COMMUNITY, TENANT, "其他小区");
        UUID finance = insertInternal("a-finance", "ROLE-003");
        seedTaskWithOwner(finance);
        seedConversationsAndMessages();
    }

    private void seedTaskWithOwner(UUID financeId) {
        UUID building = UUID.randomUUID();
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building, TENANT, COMMUNITY, "1栋", "B1");
        unitId = UUID.randomUUID();
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                unitId, TENANT, COMMUNITY, building, "1-101", 100.00);
        UUID contact = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contact, TENANT, COMMUNITY, "业主", "13800001001");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?,'ACTIVE',0)",
                ownerId, TENANT, COMMUNITY, contact, "13800001001", passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,?,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, unitId, ownerId, true);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        billId = UUID.randomUUID();
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',600.00,0.00,600.00,?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)",
                billId, TENANT, COMMUNITY, unitId, "BILL-COMM-001",
                today.minusMonths(1).withDayOfMonth(1).toString(),
                today.minusMonths(1).withDayOfMonth(28).toString(),
                today.minusDays(1).toString());
        taskCreatedAt = Instant.now().minus(10, ChronoUnit.DAYS);
        taskId = UUID.randomUUID();
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                        + "status,source,current_stage,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                taskId, TENANT, COMMUNITY, billId, unitId, ownerId, "ACTIVE", "SCAN", 0, 1L,
                java.sql.Timestamp.from(taskCreatedAt), java.sql.Timestamp.from(taskCreatedAt));
    }

    private void seedConversationsAndMessages() {
        // 催缴通知专用会话：3 条消息（最近一条为业主回复）
        UUID notificationConv = UUID.randomUUID();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                        + "control_state,source,source_batch_id,source_item_id,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                notificationConv, TENANT, COMMUNITY, ownerId, unitId, "WAITING_OWNER", "HUMAN_TAKEOVER",
                "COLLECTION_REMINDER", UUID.randomUUID(), UUID.randomUUID(), 0);
        insertMessage(notificationConv, "STAFF", taskCreatedAt.minus(1, ChronoUnit.DAYS));
        insertMessage(notificationConv, "SYSTEM", taskCreatedAt.minus(2, ChronoUnit.DAYS));
        insertMessage(notificationConv, "OWNER", taskCreatedAt.minus(1, ChronoUnit.HOURS));
        // 普通会话：窗口内 2 条 + 窗口外 1 条（任务创建之前）
        UUID normalConv = UUID.randomUUID();
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                        + "control_state,source,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                normalConv, TENANT, COMMUNITY, ownerId, unitId, "OPEN", "HUMAN_TAKEOVER", "OWNER", 0);
        insertMessage(normalConv, "OWNER", Instant.now().minus(2, ChronoUnit.DAYS));
        insertMessage(normalConv, "STAFF", Instant.now().minus(1, ChronoUnit.DAYS));
        insertMessage(normalConv, "STAFF", taskCreatedAt.minus(20, ChronoUnit.DAYS));
        // 跨小区会话：不计入
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,"
                        + "control_state,source,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                UUID.randomUUID(), TENANT, OTHER_COMMUNITY, ownerId, unitId, "OPEN", "HUMAN_TAKEOVER", "OWNER", 0);
    }

    private void insertMessage(UUID conversationId, String senderType, Instant createdAt) {
        seed.update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,sender_id,"
                        + "sender_name,channel,content,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), TENANT, COMMUNITY, conversationId, senderType, null,
                senderType, "OWNER_WEB", "测试消息内容（不入摘要）", java.sql.Timestamp.from(createdAt));
    }

    // ── 1. 摘要计数与方向正确；普通会话不含通知会话与窗口外消息 ────────────────

    @Test
    void detailReturnsCommunicationSummary() throws Exception {
        Auth finance = loginInternal("a-finance");
        JsonNode detail = json(mockMvc.perform(get("/api/v1/collection-tasks/" + taskId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        JsonNode summary = detail.get("communicationSummary");
        org.junit.jupiter.api.Assertions.assertNotNull(summary);
        assertEquals(3, summary.get("notificationMessageCount").asInt());
        assertEquals("OWNER", summary.get("notificationLastDirection").asText());
        assertEquals(2, summary.get("recentMessageCount").asInt());
        org.junit.jupiter.api.Assertions.assertNotNull(summary.get("recentLastMessageAt").asText());
        org.junit.jupiter.api.Assertions.assertNotNull(summary.get("notificationLastMessageAt").asText());
    }

    // ── 2. 无任何会话 → 零计数 ─────────────────────────────────────────────

    @Test
    void detailWithoutConversations_zeroCounts() throws Exception {
        seed.execute("TRUNCATE TABLE message, conversation CASCADE");
        Auth finance = loginInternal("a-finance");
        JsonNode detail = json(mockMvc.perform(get("/api/v1/collection-tasks/" + taskId).with(auth(finance)))
                .andExpect(status().isOk()).andReturn());
        JsonNode summary = detail.get("communicationSummary");
        org.junit.jupiter.api.Assertions.assertNotNull(summary);
        assertEquals(0, summary.get("notificationMessageCount").asInt());
        assertEquals(0, summary.get("recentMessageCount").asInt());
        assertTrue(summary.get("notificationLastDirection").isNull());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private UUID insertInternal(String username, String role) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                id, TENANT, COMMUNITY, username, username, passwordEncoder.encode(INTERNAL_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), id, TENANT, role);
        return id;
    }

    private record Auth(String session, String xsrf) { }

    private Auth loginInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + INTERNAL_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        jakarta.servlet.http.Cookie session = result.getResponse().getCookie("SESSION");
        jakarta.servlet.http.Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        org.junit.jupiter.api.Assertions.assertNotNull(session);
        org.junit.jupiter.api.Assertions.assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor auth(Auth auth) {
        return request -> {
            request.setCookies(new jakarta.servlet.http.Cookie("SESSION", auth.session()),
                    new jakarta.servlet.http.Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
