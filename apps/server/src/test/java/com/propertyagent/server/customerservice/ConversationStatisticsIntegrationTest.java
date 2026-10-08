package com.propertyagent.server.customerservice;

import com.propertyagent.server.shared.TenantContext;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会话统计集成测试（TEST-CS-002，FR-CS-011/AC-047，07.b）。
 *
 * <p>覆盖：全量计数不受分页影响、statDate cohort 边界、跨日首响回填、
 * 事件双条件（created_at &lt;= asOf）、AGENT 回复不构成首响、偶数样本中位数
 * 取中间两值算术平均、零样本 null/0 与"暂无样本"语义、PAUSED 三 scope 筛选、
 * agentPaused 与底层 controlState 并存且不增加 humanTakeoverCount、
 * 权限（ROLE-001/002 可、ROLE-003/004 拒绝）、Intent 主题恒 unavailable、
 * keyword 筛选与列表共享语义、历史 statDate 只选 cohort 不回放状态。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class ConversationStatisticsIntegrationTest {

    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static final String PASSWORD = "Seed@2026";

    private static final UUID OWNER1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000001");
    private static final UUID OWNER2 = UUID.fromString("aaaa0000-0000-0000-0000-000000000002");
    private static final UUID CONTACT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000003");
    private static final UUID CONTACT2 = UUID.fromString("aaaa0000-0000-0000-0000-000000000004");
    private static final UUID BUILDING1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000005");
    private static final UUID UNIT1 = UUID.fromString("aaaa0000-0000-0000-0000-000000000006");
    private static final UUID CS_AGENT_SCOPE = UUID.fromString("a0000000-0000-0000-0000-000000000001");

    private static final UUID CONV_A = UUID.fromString("bbbb0000-0000-0000-0000-00000000000a");
    private static final UUID CONV_B = UUID.fromString("bbbb0000-0000-0000-0000-00000000000b");
    private static final UUID CONV_C = UUID.fromString("bbbb0000-0000-0000-0000-00000000000c");
    private static final UUID CONV_D = UUID.fromString("bbbb0000-0000-0000-0000-00000000000d");
    private static final UUID CONV_E = UUID.fromString("bbbb0000-0000-0000-0000-00000000000e");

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

    /** MinIO mock：importjob 依赖 bean（本测试不涉及导入，仅需存在）。 */
    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seedJdbc.execute("TRUNCATE TABLE conversation_control_event, intent, message, conversation,"
                + " idempotency_record, agent_control, property_owner_binding, owner_contact_unit,"
                + " property_unit, building, owner_account, owner_contact, role_assignment,"
                + " internal_account, spring_session_attributes, spring_session CASCADE");
        insertInternal("seed-admin", "ROLE-001");
        insertInternal("seed-cs", "ROLE-002");
        insertInternal("seed-mgr", "ROLE-003");
        insertInternal("seed-repair", "ROLE-004");
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                        + " VALUES (?, ?, ?, '张三', '13800000001')",
                CONTACT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                        + " phone, password_hash, status) VALUES (?, ?, ?, ?, '13800000001', ?, 'ACTIVE')",
                OWNER1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                CONTACT1, hash(PASSWORD));
        seedJdbc.update("INSERT INTO building (id, tenant_id, community_id, name) VALUES (?, ?, ?, '1栋')",
                BUILDING1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO property_unit (id, tenant_id, community_id, building_id, name, area)"
                        + " VALUES (?, ?, ?, ?, '101', 88.5)",
                UNIT1, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), BUILDING1);
    }

    /** 基本口径 + 偶数样本中位数 + 零样本 + sourceCounts + Intent unavailable。 */
    @Test
    void statisticsAggregatesWithEvenMedianAndZeroSample() throws Exception {
        LocalDate today = LocalDate.now(SHANGHAI);
        LocalDate statDay = today.minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        // A：OWNER_WEB 09:00 → STAFF 09:30（首响 1800s）
        insertConversation(CONV_A, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "业主报修", base);
        insertMessage(CONV_A, "STAFF", "OTHER", "收到，安排", base.plusSeconds(1800));
        // B：WECHAT 10:00，无回复（未首响）
        insertConversation(CONV_B, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_B, "OWNER", "WECHAT", "咨询账单", base.plusSeconds(3600));
        // C：PHONE 11:00，仅 AGENT 回复（AGENT 不构成首响 → 未首响）
        insertConversation(CONV_C, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_C, "OWNER", "PHONE", "投诉噪音", base.plusSeconds(7200));
        insertMessage(CONV_C, "AGENT", "OTHER", "自动回复", base.plusSeconds(7500));
        // D：OFFLINE 12:00 → STAFF 12:10（首响 600s），RESOLVED
        insertConversation(CONV_D, "RESOLVED", "AGENT_ACTIVE");
        insertMessage(CONV_D, "OWNER", "OFFLINE", "线下来访", base.plusSeconds(10800));
        insertMessage(CONV_D, "STAFF", "OTHER", "已处理", base.plusSeconds(11400));

        Auth auth = authenticateInternal("seed-admin");
        JsonNode s = stats(auth, "statDate=" + statDay);
        assertEquals(statDay.toString(), s.get("statDate").asText());
        assertEquals("Asia/Shanghai", s.get("timeZone").asText());
        assertNotNull(s.get("asOf"));
        assertEquals(4, s.get("totalCount").asInt());
        assertEquals(3, s.get("openCount").asInt());
        assertEquals(0, s.get("humanTakeoverCount").asInt());
        assertEquals(1, s.get("resolvedCount").asInt());
        assertEquals(2, s.get("unansweredCount").asInt());
        assertEquals(2, s.get("firstResponseSampleCount").asInt());
        // 偶数样本 (600, 1800) 取中间两值算术平均 = 1200
        assertEquals(1200.0, s.get("firstResponseMedianSeconds").asDouble(), 0.01);
        assertEquals(1, s.get("sourceCounts").get("OWNER_WEB").asInt());
        assertEquals(1, s.get("sourceCounts").get("WECHAT").asInt());
        assertEquals(1, s.get("sourceCounts").get("PHONE").asInt());
        assertEquals(1, s.get("sourceCounts").get("OFFLINE").asInt());
        assertEquals(0, s.get("sourceCounts").get("OTHER").asInt());
        assertEquals("UNAVAILABLE", s.get("intentTopicAvailability").asText());
    }

    /** 零样本：中位数 null、样本 0（"暂无样本"），计数类空集为 0。 */
    @Test
    void zeroSampleReturnsNullMedianAndZeroSampleCount() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        insertConversation(CONV_A, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "只有业主消息", base);

        JsonNode s = stats(authenticateInternal("seed-admin"), "statDate=" + statDay);
        assertEquals(1, s.get("totalCount").asInt());
        assertTrue(s.get("firstResponseMedianSeconds").isNull());
        assertEquals(0, s.get("firstResponseSampleCount").asInt());
        assertEquals(1, s.get("unansweredCount").asInt());
    }

    /** cohort 边界 + 跨日首响回填：owner 昨日 23:50 / STAFF 今日 00:10 回填昨日 cohort。 */
    @Test
    void crossDayFirstResponseFillsBackToEntryDate() throws Exception {
        LocalDate today = LocalDate.now(SHANGHAI);
        LocalDate yesterday = today.minusDays(1);
        LocalDate dayBefore = today.minusDays(2);
        Instant entry = dayBefore.atTime(23, 50).atZone(SHANGHAI).toInstant();
        Instant reply = yesterday.atTime(0, 10).atZone(SHANGHAI).toInstant();
        insertConversation(CONV_E, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_E, "OWNER", "OWNER_WEB", "深夜报修", entry);
        insertMessage(CONV_E, "STAFF", "OTHER", "次日回复", reply);

        Auth auth = authenticateInternal("seed-admin");
        // 前日 cohort：会话进入，首响按真实间隔 1200s 计入（跨日回复回填）
        JsonNode yesterdayStats = stats(auth, "statDate=" + dayBefore);
        assertEquals(1, yesterdayStats.get("totalCount").asInt());
        assertEquals(1, yesterdayStats.get("firstResponseSampleCount").asInt());
        assertEquals(1200.0, yesterdayStats.get("firstResponseMedianSeconds").asDouble(), 0.01);
        assertEquals(0, yesterdayStats.get("unansweredCount").asInt());
        // 昨日 cohort：最早 OWNER 消息不在该窗口（前日 23:50 进线），不进入
        JsonNode todayStats = stats(auth, "statDate=" + yesterday);
        assertEquals(0, todayStats.get("totalCount").asInt());
    }

    /** PAUSED 三 scope 筛选 + agentPaused 并存 + 不增加 humanTakeoverCount。 */
    @Test
    void pausedFilterMatchesThreeScopesAndKeepsUnderlyingState() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        // A：HUMAN_TAKEOVER + CONVERSATION scope 暂停
        insertConversation(CONV_A, "OPEN", "HUMAN_TAKEOVER");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "会话A", base);
        // B：OWNER scope 暂停（OWNER1 是其 owner）
        insertConversation(CONV_B, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_B, "OWNER", "WECHAT", "会话B", base);
        // C：独立业主 OWNER2，无任何暂停（OWNER1 的 OWNER scope 暂停不应命中 C）
        insertOwner2();
        insertConversationForOwner(CONV_C, OWNER2, "WAITING_STAFF", "AGENT_ACTIVE");
        insertMessage(CONV_C, "OWNER", "PHONE", "会话C", base);
        insertAgentControl("CONVERSATION", CONV_A);
        insertAgentControl("OWNER", OWNER1);

        Auth auth = authenticateInternal("seed-admin");
        JsonNode paused = stats(auth, "statDate=" + statDay + "&controlState=PAUSED");
        assertEquals(2, paused.get("totalCount").asInt());
        // PAUSED 是叠加事实：不改变底层 controlState 计数（A=HUMAN_TAKEOVER 计 1，B=AGENT_ACTIVE 不计）
        assertEquals(1, paused.get("humanTakeoverCount").asInt());

        // 列表同语义：controlState=PAUSED 命中 A、B，且保留底层状态 + agentPaused=true
        JsonNode list = list(auth, "controlState=PAUSED");
        assertEquals(2, list.get("total").asInt());
        for (int i = 0; i < list.get("items").size(); i++) {
            JsonNode item = list.get("items").get(i);
            assertTrue(item.get("agentPaused").asBoolean(), "PAUSED 筛选命中的行应标记 agentPaused");
        }

        // AGENT scope 全局暂停：全部命中
        insertAgentControl("AGENT", CS_AGENT_SCOPE);
        JsonNode allPaused = stats(auth, "statDate=" + statDay + "&controlState=PAUSED");
        assertEquals(3, allPaused.get("totalCount").asInt());
    }

    /** 全量计数不受分页影响：翻页后统计一致，且等于列表 total。 */
    @Test
    void statisticsArePaginationInvariant() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.fromString(String.format("bbbb0000-0000-0000-0000-%012d", i + 1));
            insertConversation(id, "OPEN", "AGENT_ACTIVE");
            insertMessage(id, "OWNER", "OWNER_WEB", "消息" + i, base.plusSeconds(i * 60L));
        }
        Auth auth = authenticateInternal("seed-admin");
        JsonNode s1 = stats(auth, "statDate=" + statDay);
        JsonNode page2 = list(auth, "offset=2&limit=2");
        JsonNode s2 = stats(auth, "statDate=" + statDay);
        assertEquals(5, s1.get("totalCount").asInt());
        assertEquals(2, page2.get("items").size());
        assertEquals(s1.get("totalCount").asInt(), s2.get("totalCount").asInt());
        assertEquals(5, page2.get("total").asInt());
    }

    /** keyword 筛选与列表共享语义（消息内容段）。 */
    @Test
    void keywordFilterSharedWithListSemantics() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        insertConversation(CONV_A, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "kitchen leak repair", base);
        insertConversation(CONV_B, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_B, "OWNER", "WECHAT", "billing question", base);

        Auth auth = authenticateInternal("seed-admin");
        JsonNode s = stats(auth, "statDate=" + statDay + "&keyword=leak");
        assertEquals(1, s.get("totalCount").asInt());
        JsonNode list = list(auth, "keyword=leak");
        assertEquals(1, list.get("total").asInt());
    }

    /** 权限：ROLE-001/002 可用，ROLE-003/004 拒绝（403）。 */
    @Test
    void statisticsRequireStaffRole() throws Exception {
        mockMvc.perform(get("/api/v1/conversations/statistics"))
                .andExpect(status().isUnauthorized());
        for (String username : List.of("seed-mgr", "seed-repair")) {
            Auth auth = authenticateInternal(username);
            mockMvc.perform(get("/api/v1/conversations/statistics").with(withXsrf(auth)))
                    .andExpect(status().isForbidden());
        }
        for (String username : List.of("seed-admin", "seed-cs")) {
            Auth auth = authenticateInternal(username);
            mockMvc.perform(get("/api/v1/conversations/statistics").with(withXsrf(auth)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.intentTopicAvailability").value("UNAVAILABLE"));
        }
    }

    /** 历史 statDate 只选择 cohort，不回放历史状态（当前状态计数按 asOf 快照）。 */
    @Test
    void historicalStatDateSelectsCohortWithoutStateReplay() throws Exception {
        LocalDate today = LocalDate.now(SHANGHAI);
        LocalDate yesterday = today.minusDays(1);
        Instant entry = yesterday.atTime(10, 0).atZone(SHANGHAI).toInstant();
        // 昨日进线，今天已 RESOLVED（状态是当前事实）
        insertConversation(CONV_A, "RESOLVED", "AGENT_ACTIVE");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "昨日进线", entry);
        insertMessage(CONV_A, "STAFF", "OTHER", "已解决", entry.plusSeconds(600));

        JsonNode s = stats(authenticateInternal("seed-admin"), "statDate=" + yesterday);
        assertEquals(1, s.get("totalCount").asInt());
        assertEquals(1, s.get("resolvedCount").asInt());
        assertEquals(0, s.get("openCount").asInt());
        assertEquals(600.0, s.get("firstResponseMedianSeconds").asDouble(), 0.01);
    }

    /** 事件双条件：asOf 之后创建的未来消息不进 cohort/首响（M5 Review ⚠️-4）。 */
    @Test
    void futureMessagesAfterAsOfAreExcluded() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        Instant future = Instant.now().plusSeconds(3600);
        // A：消息在 asOf 之后 → 事件双条件排除，不入 cohort
        insertConversation(CONV_A, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "未来消息", future);
        // B：正常过去消息 → 入 cohort
        insertConversation(CONV_B, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_B, "OWNER", "WECHAT", "过去消息", base);
        JsonNode s = stats(authenticateInternal("seed-admin"), "statDate=" + statDay);
        assertEquals(1, s.get("totalCount").asInt());
    }

    /** keyword 姓名段/房屋段与列表同语义（⚠️-4：两套实现最易漂移处）。 */
    @Test
    void keywordMatchesNameAndUnitSegmentsLikeList() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        insertConversation(CONV_A, "OPEN", "AGENT_ACTIVE");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "普通消息", base);
        Auth auth = authenticateInternal("seed-admin");
        // 姓名段：seedFixture 的联系人名"张三"
        JsonNode s1 = stats(auth, "statDate=" + statDay + "&keyword=zhang");
        assertEquals(0, s1.get("totalCount").asInt(), "无命中关键词不误报");
        JsonNode s2 = stats(auth, "statDate=" + statDay + "&keyword=" + java.net.URLEncoder.encode("张三", "UTF-8"));
        JsonNode list2 = list(auth, "keyword=" + java.net.URLEncoder.encode("张三", "UTF-8"));
        // 房屋段：unit 名"101"
        JsonNode s3 = stats(auth, "statDate=" + statDay + "&keyword=101");
        JsonNode list3 = list(auth, "keyword=101");
        assertEquals(s2.get("totalCount").asInt(), list2.get("total").asInt(), "姓名段统计/列表口径一致");
        assertEquals(s3.get("totalCount").asInt(), list3.get("total").asInt(), "房屋段统计/列表口径一致");
        assertEquals(1, s3.get("totalCount").asInt());
    }

    /** 非法枚举值返回 400，不静默全 0（⚠️-3）。 */
    @Test
    void invalidFilterValuesReturn400() throws Exception {
        Auth auth = authenticateInternal("seed-admin");
        mockMvc.perform(get("/api/v1/conversations/statistics?status=FOO").with(withXsrf(auth)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/conversations/statistics?controlState=BAR").with(withXsrf(auth)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/conversations?status=FOO").with(withXsrf(auth)))
                .andExpect(status().isBadRequest());
    }

    /** 列表行保留底层 controlState 且详情接口返回 agentPaused（⚠️-4 补断言）。 */
    @Test
    void listAndDetailKeepUnderlyingStateWithAgentPaused() throws Exception {
        LocalDate statDay = LocalDate.now(SHANGHAI).minusDays(1);
        Instant base = statDay.atTime(9, 0).atZone(SHANGHAI).toInstant();
        insertConversation(CONV_A, "OPEN", "HUMAN_TAKEOVER");
        insertMessage(CONV_A, "OWNER", "OWNER_WEB", "会话A", base);
        insertAgentControl("CONVERSATION", CONV_A);
        Auth auth = authenticateInternal("seed-admin");
        JsonNode list = list(auth, "controlState=PAUSED");
        JsonNode item = list.get("items").get(0);
        assertEquals("HUMAN_TAKEOVER", item.get("controlState").asText(), "底层 controlState 不被 PAUSED 覆盖");
        assertTrue(item.get("agentPaused").asBoolean());
        MvcResult detail = mockMvc.perform(get("/api/v1/conversations/" + CONV_A).with(withXsrf(auth)))
                .andExpect(status().isOk()).andReturn();
        JsonNode d = readJson(detail);
        assertTrue(d.get("agentPaused").asBoolean(), "详情返回 agentPaused");
        assertEquals("HUMAN_TAKEOVER", d.get("controlState").asText());
    }

    /** CUSTOMER_SERVICE_AGENT_SCOPE_ID 三处硬编码一致性防漂移（⚠️-6）。 */
    @Test
    void agentScopeIdConstantsStayConsistent() throws Exception {
        UUID repositoryConstant = UUID.fromString("a0000000-0000-0000-0000-000000000001");
        Class<?> repo = Class.forName(
                "com.propertyagent.server.customerservice.repository.ConversationRepositoryImpl");
        java.lang.reflect.Field f = repo.getDeclaredField("CUSTOMER_SERVICE_AGENT_SCOPE_ID");
        f.setAccessible(true);
        assertEquals(repositoryConstant, f.get(null), "RepositoryImpl 常量与 Domain Model ENTITY-AGT-002 约定一致");
        Class<?> app = Class.forName(
                "com.propertyagent.server.customerservice.application.ConversationApplicationService");
        java.lang.reflect.Field f2 = app.getDeclaredField("CUSTOMER_SERVICE_AGENT_SCOPE_ID");
        f2.setAccessible(true);
        assertEquals(repositoryConstant, f2.get(null), "ApplicationService 常量与 RepositoryImpl 一致");
    }

    // ---------- 数据与请求辅助 ----------

    private void insertInternal(String username, String role) {
        UUID id = UUID.randomUUID();
        seedJdbc.update("INSERT INTO internal_account (id, tenant_id, community_id, username,"
                        + " display_name, password_hash, status) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')",
                id, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), username,
                username, hash(PASSWORD));
        seedJdbc.update("INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                + " VALUES (?, ?, ?, ?)", UUID.randomUUID(), id,
                UUID.fromString(TENANT_A), role);
    }

    private void insertConversation(UUID id, String status, String controlState) {
        insertConversationForOwner(id, OWNER1, status, controlState);
    }

    private void insertConversationForOwner(UUID id, UUID ownerId, String status, String controlState) {
        seedJdbc.update("INSERT INTO conversation (id, tenant_id, community_id, owner_account_id,"
                        + " unit_id, status, control_state) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A), ownerId, UNIT1,
                status, controlState);
    }

    /** OWNER2：与 OWNER1 无暂停关联的对照业主。 */
    private void insertOwner2() {
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone)"
                        + " VALUES (?, ?, ?, '李四', '13800000002')",
                CONTACT2, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id,"
                        + " phone, password_hash, status) VALUES (?, ?, ?, ?, '13800000002', ?, 'ACTIVE')",
                OWNER2, UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                CONTACT2, hash(PASSWORD));
    }

    private void insertMessage(UUID conversationId, String senderType, String channel,
                               String content, Instant createdAt) {
        seedJdbc.update("INSERT INTO message (id, tenant_id, community_id, conversation_id,"
                        + " sender_type, sender_name, channel, content, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, '测试用户', ?, ?, ?)",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                conversationId, senderType, channel, content,
                java.sql.Timestamp.from(createdAt));
    }

    private void insertAgentControl(String scopeType, UUID scopeId) {
        seedJdbc.update("INSERT INTO agent_control (id, tenant_id, community_id, scope_type,"
                        + " scope_id, state, reason, operated_by, operated_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'PAUSED', '测试暂停', ?, now())",
                UUID.randomUUID(), UUID.fromString(TENANT_A), UUID.fromString(COMMUNITY_A),
                scopeType, scopeId, OWNER1);
    }

    private JsonNode stats(Auth auth, String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/conversations/statistics?" + query)
                        .with(withXsrf(auth)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private JsonNode list(Auth auth, String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/conversations?" + query).with(withXsrf(auth)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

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

    private String hash(String raw) {
        return passwordEncoder.encode(raw);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
