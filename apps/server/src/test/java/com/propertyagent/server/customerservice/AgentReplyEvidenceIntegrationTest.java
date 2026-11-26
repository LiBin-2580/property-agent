package com.propertyagent.server.customerservice;

import com.propertyagent.server.knowledge.support.KnowledgeWikiFixtures;
import com.propertyagent.server.knowledge.support.KnowledgeWikiFixtures.SeededPage;
import com.propertyagent.server.shared.ServiceAuthSigner;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 客服回答 TOCTOU 硬门禁与业主端裁剪集成测试（P018 §5.2 / Ticket 02 验收 3、4）。
 *
 * <p>真实 PostgreSQL + serviceAuth + MockMvc：客服 {@code ANSWER} 的空引用、缺
 * {@code sectionId}、未知/跨域/非 OWNER 章节、检索后页面停用竞态一律在幂等落库前
 * 返回 {@code 409 KNOWLEDGE_EVIDENCE_INVALID}（零消息、零幂等占位、REJECTED 审计）；
 * 合法回答落到业主端后必须裁剪内部 {@code versionId/sectionId}，管理端完整保留。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AgentReplyEvidenceIntegrationTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String PASSWORD = "Evidence@2026";
    private static final String OWNER_PHONE = "13900001111";
    private static final String MANAGER_USERNAME = "evidence-manager";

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
        registry.add("app.seed.tenant-id", TENANT_ID::toString);
        registry.add("app.seed.community-id", COMMUNITY_ID::toString);
    }

    @MockitoBean
    private MinioClient minioClient;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ServiceAuthSigner serviceAuthSigner;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private UUID ownerAccountId;
    private UUID conversationId;
    private UUID ownerMessageId;
    private UUID runId;

    @BeforeEach
    void resetFixtures() {
        seed.update("DELETE FROM knowledge_gap_occurrence");
        seed.update("DELETE FROM knowledge_gap");
        seed.update("DELETE FROM knowledge_link");
        seed.update("DELETE FROM knowledge_citation");
        seed.update("DELETE FROM knowledge_section");
        seed.update("DELETE FROM knowledge_article_audience");
        seed.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        seed.update("DELETE FROM knowledge_article_version");
        seed.update("DELETE FROM knowledge_article");
        // message 不可变：DELETE 被行触发器拒绝，夹具统一 TRUNCATE（不触发行触发器）。
        seed.execute("""
                TRUNCATE TABLE audit_event, conversation_control_event, intent, message, conversation,
                    idempotency_record, work_item, property_owner_binding, property_unit, building,
                    owner_account, owner_contact, role_assignment, internal_account, agent_run,
                    spring_session_attributes, spring_session CASCADE
                """);

        UUID contactId = UUID.randomUUID();
        seed.update("""
                INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, version)
                VALUES (?, ?, ?, '王五', ?, 0)
                """, contactId, TENANT_ID, COMMUNITY_ID, OWNER_PHONE);
        ownerAccountId = UUID.randomUUID();
        seed.update("""
                INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,
                    password_hash, status, version)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)
                """, ownerAccountId, TENANT_ID, COMMUNITY_ID, contactId, OWNER_PHONE,
                passwordEncoder.encode(PASSWORD));
        conversationId = UUID.randomUUID();
        seed.update("""
                INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status,
                    control_state, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())
                """, conversationId, TENANT_ID, COMMUNITY_ID, ownerAccountId);
        ownerMessageId = UUID.randomUUID();
        seed.update("""
                INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type,
                    sender_id, sender_name, channel, content, created_at)
                VALUES (?, ?, ?, ?, 'OWNER', ?, '王五', 'OWNER_WEB', '停车规定是什么？', NOW())
                """, ownerMessageId, TENANT_ID, COMMUNITY_ID, conversationId, ownerAccountId);
        runId = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, ownerMessageId);

        seed.update("""
                INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,
                    password_hash, status, version)
                VALUES (?, ?, ?, ?, '证据经理', ?, 'ACTIVE', 0)
                """, UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, MANAGER_USERNAME,
                passwordEncoder.encode(PASSWORD));
        seed.update("""
                INSERT INTO role_assignment (id, account_id, tenant_id, role)
                VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')
                """, UUID.randomUUID(), MANAGER_USERNAME, TENANT_ID);
    }

    @Test
    void answerWithoutSources_isRejectedBeforeIdempotency() throws Exception {
        var response = reply("{\"conversationId\":\"" + conversationId
                + "\",\"content\":\"停车规定如下\",\"kind\":\"ANSWER\",\"sources\":[]}",
                "evt-empty-sources");

        assertRejected(response);
        assertNoMessageWritten();
        assertEquals(0L, idempotencyRows("agent-tool:reply-message:evt-empty-sources"));
        assertEquals(0L, idempotencyRows("agent-reply:evt-empty-sources"));
    }

    @Test
    void answerWithSourceMissingSectionId_isRejected() throws Exception {
        var response = reply("{\"conversationId\":\"" + conversationId + "\",\"content\":\"停车规定如下\","
                + "\"kind\":\"ANSWER\",\"sources\":[{\"reference\":\"knowledge:page#sec-1\","
                + "\"title\":\"停车规定\",\"snippet\":\"正文\"}]}", "evt-missing-section");

        assertRejected(response);
        assertNoMessageWritten();
    }

    @Test
    void answerWithUnknownOrCrossTenantSection_isRejected() throws Exception {
        UUID foreignTenant = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        UUID foreignCommunity = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        seed.update("""
                INSERT INTO tenant (id, name, status) VALUES (?, '租户 D', 'ACTIVE')
                ON CONFLICT (id) DO NOTHING
                """, foreignTenant);
        seed.update("""
                INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, 'D 小区', 'ACTIVE')
                ON CONFLICT (id) DO NOTHING
                """, foreignCommunity, foreignTenant);
        SeededPage foreign = KnowledgeWikiFixtures.seedPage(seed, foreignTenant, foreignCommunity,
                "page-foreign", "他租户制度", "OWNER", null, "制度", "摘要", List.of(), "[]", "他租户正文");

        for (UUID sectionId : List.of(UUID.randomUUID(),
                foreign.sections().get(0).sectionId())) {
            var response = reply("{\"conversationId\":\"" + conversationId
                    + "\",\"content\":\"停车规定如下\",\"kind\":\"ANSWER\",\"sources\":[{\"reference\":\"knowledge:x#sec-1\","
                    + "\"sectionId\":\"" + sectionId + "\"}]}", "evt-unknown-" + sectionId);
            assertRejected(response);
        }
        assertNoMessageWritten();
    }

    @Test
    void answerWithStaffAudienceSection_isRejected() throws Exception {
        SeededPage staffPage = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-staff", "内部指引", "STAFF", null, "内部", "摘要", List.of(), "[]", "内部正文");

        var response = reply(answerBody(staffPage.sections().get(0).sectionId()), "evt-staff-audience");

        assertRejected(response);
        assertNoMessageWritten();
    }

    @Test
    void answerAfterPageDisabled_isRejected() throws Exception {
        SeededPage page = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-toctou", "停车规定", "制度", "摘要", List.of(), "[]", "停车正文");
        // 模拟「检索之后页面被停用」的 TOCTOU 竞态。
        seed.update("""
                UPDATE knowledge_article SET status = 'DISABLED', published_version_id = NULL
                 WHERE id = ?
                """, page.articleId());

        var response = reply(answerBody(page.sections().get(0).sectionId()), "evt-disabled");

        assertRejected(response);
        assertNoMessageWritten();
    }

    @Test
    void answerAfterOwnerAudienceRemoved_isRejected() throws Exception {
        SeededPage page = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-audience", "停车规定", "制度", "摘要", List.of(), "[]", "停车正文");
        seed.update("""
                UPDATE knowledge_article_audience SET audience = 'STAFF'
                 WHERE tenant_id = ? AND community_id = ? AND article_id = ?
                """, TENANT_ID, COMMUNITY_ID, page.articleId());

        var response = reply(answerBody(page.sections().get(0).sectionId()), "evt-audience");

        assertRejected(response);
        assertNoMessageWritten();
    }

    @Test
    void validAnswerWithOwnerSection_isSentAndOwnerProjectionStripsInternalIds() throws Exception {
        SeededPage page = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-valid", "停车规定", "制度", "停车摘要", List.of(), "[]", "停车正文内容");
        UUID sectionId = page.sections().get(0).sectionId();
        String body = "{\"conversationId\":\"" + conversationId + "\",\"content\":\"按《停车规定》执行\","
                + "\"kind\":\"ANSWER\",\"sources\":[{\"reference\":\"knowledge:" + page.articleId()
                + "#sec-1\",\"title\":\"停车规定\",\"snippet\":\"停车正文内容\","
                + "\"versionId\":\"" + page.versionId() + "\",\"sectionId\":\"" + sectionId + "\","
                + "\"anchor\":\"sec-1\",\"headingPath\":[\"第一章\",\"停车\"]}]}";

        var response = reply(body, "evt-valid");

        assertEquals(200, response.getStatus(), response.getContentAsString());
        JsonNode result = readJson(response);
        assertEquals("EXECUTED", result.path("outcome").asText());
        assertEquals(1L, countMessages("AGENT"), "合法回答必须落库一条 AGENT 消息");
        assertTrue(agentMessageSourcesJson().contains(sectionId.toString()),
                "持久化引用必须保留内部 sectionId 供追溯");

        // 业主端：裁剪 versionId/sectionId
        Auth owner = authenticateOwner();
        JsonNode ownerDetail = readJson(mockMvc.perform(get("/api/v1/owner/conversations/" + conversationId)
                        .with(withXsrf(owner)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isOk())
                .andReturn());
        JsonNode ownerSources = agentSources(ownerDetail);
        assertEquals(1, ownerSources.size());
        JsonNode ownerSource = ownerSources.get(0);
        assertEquals("knowledge:" + page.articleId() + "#sec-1", ownerSource.path("reference").asText());
        assertEquals("停车正文内容", ownerSource.path("snippet").asText());
        assertTrue(ownerSource.path("versionId").isNull(), "业主端不得出现 versionId");
        assertTrue(ownerSource.path("sectionId").isNull(), "业主端不得出现 sectionId");
        assertEquals(2, ownerSource.path("headingPath").size(), "非敏感追溯字段保持可读");

        // 管理端：完整保留 versionId/sectionId 且 headingPath 数组可反序列化
        Auth manager = authenticateInternal();
        JsonNode staffDetail = readJson(mockMvc.perform(get("/api/v1/conversations/" + conversationId)
                        .with(withXsrf(manager)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isOk())
                .andReturn());
        JsonNode staffSource = agentSources(staffDetail).get(0);
        assertEquals(page.versionId().toString(), staffSource.path("versionId").asText());
        assertEquals(sectionId.toString(), staffSource.path("sectionId").asText());
        assertEquals("sec-1", staffSource.path("anchor").asText());
        assertEquals("第一章", staffSource.path("headingPath").get(0).asText());
    }

    @Test
    void clarifyWithEmptySources_isAllowed() throws Exception {
        var response = reply("{\"conversationId\":\"" + conversationId + "\",\"content\":\"请提供楼栋号\","
                + "\"kind\":\"CLARIFY\",\"followUpQuestions\":[\"几栋几单元？\"],\"sources\":[]}",
                "evt-clarify");

        assertEquals(200, response.getStatus(), response.getContentAsString());
        assertEquals(1L, countMessages("AGENT"));
    }

    // ---------- 辅助 ----------

    private String answerBody(UUID sectionId) {
        return "{\"conversationId\":\"" + conversationId + "\",\"content\":\"停车规定如下\","
                + "\"kind\":\"ANSWER\",\"sources\":[{\"reference\":\"knowledge:x#sec-1\","
                + "\"title\":\"停车规定\",\"snippet\":\"正文\",\"sectionId\":\"" + sectionId + "\"}]}";
    }

    private org.springframework.mock.web.MockHttpServletResponse reply(String body, String idempotencyKey)
            throws Exception {
        String path = "/internal/agent-tools/reply-message";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bytes);
        return mockMvc.perform(post(path)
                        .header("X-Agent-Run-Id", runId.toString())
                        .header("Idempotency-Key", idempotencyKey)
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bytes))
                .andReturn().getResponse();
    }

    private void assertRejected(org.springframework.mock.web.MockHttpServletResponse response)
            throws Exception {
        assertEquals(409, response.getStatus(), response.getContentAsString());
        JsonNode error = readJson(response);
        assertEquals("KNOWLEDGE_EVIDENCE_INVALID", error.path("code").asText());
        Long rejected = seed.queryForObject("""
                SELECT count(*) FROM audit_event
                 WHERE tenant_id = ? AND result = 'REJECTED' AND reason = 'KNOWLEDGE_EVIDENCE_INVALID'
                """, Long.class, TENANT_ID);
        assertNotNull(rejected);
        assertTrue(rejected >= 1, "拒绝必须写入 REJECTED 审计");
    }

    private void assertNoMessageWritten() {
        assertEquals(0L, countMessages("AGENT"), "拒绝不得写入 AGENT 消息");
        assertEquals(1L, countMessages("OWNER"), "业主原消息保持不变");
    }

    private long countMessages(String senderType) {
        Long count = seed.queryForObject("""
                SELECT count(*) FROM message WHERE conversation_id = ? AND sender_type = ?
                """, Long.class, conversationId, senderType);
        assertNotNull(count);
        return count;
    }

    private long idempotencyRows(String key) {
        Long count = seed.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id = ? AND key = ?",
                Long.class, TENANT_ID, key);
        assertNotNull(count);
        return count;
    }

    private String agentMessageSourcesJson() {
        List<String> sources = seed.queryForList("""
                SELECT sources::text FROM message
                 WHERE conversation_id = ? AND sender_type = 'AGENT'
                """, String.class, conversationId);
        assertFalse(sources.isEmpty(), "应存在 AGENT 消息");
        return sources.get(0);
    }

    private JsonNode agentSources(JsonNode conversationDetail) {
        for (JsonNode message : conversationDetail.path("messages")) {
            if ("AGENT".equals(message.path("senderType").asText())) {
                return message.path("sources");
            }
        }
        throw new AssertionError("响应中缺少 AGENT 消息");
    }

    private JsonNode readJson(org.springframework.mock.web.MockHttpServletResponse response)
            throws Exception {
        return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticateOwner() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + OWNER_PHONE + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isOk())
                .andReturn();
        return auth(result);
    }

    private Auth authenticateInternal() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + MANAGER_USERNAME + "\",\"password\":\""
                                + PASSWORD + "\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isOk())
                .andReturn();
        return auth(result);
    }

    private static Auth auth(MvcResult result) {
        Cookie session = result.getResponse().getCookie("SESSION");
        assertNotNull(session, "登录响应必须带 SESSION cookie");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.sessionId()),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken());
            return request;
        };
    }
}
