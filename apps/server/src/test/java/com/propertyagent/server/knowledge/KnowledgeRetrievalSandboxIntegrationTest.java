package com.propertyagent.server.knowledge;

import com.propertyagent.server.knowledge.application.KnowledgeSandboxRuntimeClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P018 Phase 2 T02（TEST-KB-008）：ROLE-001 检索调试沙盒零副作用、限流与诊断验证。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KnowledgeRetrievalSandboxIntegrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";
    private static final String SANDBOX_PATH = "/api/v1/knowledge/retrieval-sandbox";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT);
        registry.add("app.seed.community-id", () -> COMMUNITY);
        registry.add("app.knowledge.sandbox.per-minute-limit", () -> "6");
        registry.add("app.knowledge.sandbox.per-day-limit", () -> "20");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwordEncoder;
    @MockitoBean private KnowledgeSandboxRuntimeClient sandboxRuntime;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private Auth admin;
    private Auth customerService;

    @BeforeEach
    void setUp() throws Exception {
        reset(sandboxRuntime);
        seed.update("DELETE FROM knowledge_curation_job_gap");
        seed.update("DELETE FROM knowledge_gap_occurrence");
        seed.update("DELETE FROM knowledge_link");
        seed.update("DELETE FROM knowledge_citation");
        seed.update("DELETE FROM knowledge_section");
        seed.update("DELETE FROM knowledge_article_audience");
        seed.update("DELETE FROM knowledge_article_source_link");
        seed.update("DELETE FROM knowledge_article_event");
        seed.update("UPDATE knowledge_article SET published_version_id = NULL, status = 'DRAFT'");
        seed.update("DELETE FROM knowledge_article_version");
        seed.update("DELETE FROM knowledge_gap");
        seed.update("DELETE FROM knowledge_article");
        seed.update("DELETE FROM knowledge_curation_job");
        seed.update("DELETE FROM knowledge_source_document");
        seed.update("DELETE FROM role_assignment");
        seed.update("DELETE FROM internal_account");
        // 确保即使 curation_outbound_enabled = FALSE，OWNER 视角沙盒也可用
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = FALSE "
                + "WHERE tenant_id = ? AND community_id = ?",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));

        seedAccount("sb_admin", "Admin@2026!", "ROLE-001");
        seedAccount("sb_cs", "Cs@2026!", "ROLE-002");
        admin = login("sb_admin", "Admin@2026!");
        customerService = login("sb_cs", "Cs@2026!");
    }

    @Test
    @Order(1)
    void sandboxRunsTwoStepOwnerDryRunWithZeroBusinessSideEffectsAndWritesAudit() throws Exception {
        // 1) ROLE-002 调用必须 403
        mvc.perform(post(SANDBOX_PATH).with(xsrf(customerService))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"停车费多少钱\"}"))
                .andExpect(status().isForbidden());

        // 2) 准备 1 篇 OWNER 已发布页 + 1 篇仅 STAFF 已发布页（沙盒绝不得把 STAFF 页送给模型）
        String ownerPageId = createAndPublish("停车收费说明", "## 收费标准\n地下车位每月 300 元。",
                List.of(Map.of("audience", "OWNER")), true);
        createAndPublish("内部保密预案", "## 保密\n仅经理可见",
                List.of(Map.of("audience", "STAFF")), false);

        UUID versionId = seed.queryForObject(
                "SELECT published_version_id FROM knowledge_article WHERE id = ?",
                UUID.class, UUID.fromString(ownerPageId));
        UUID sectionId = seed.queryForObject(
                "SELECT id FROM knowledge_section WHERE version_id = ? ORDER BY ordinal LIMIT 1",
                UUID.class, versionId);

        when(sandboxRuntime.navigate(any(), anyInt())).thenAnswer(inv -> {
            KnowledgeSandboxRuntimeClient.NavigateRequest req = inv.getArgument(0);
            assertEquals(1, req.catalog().size(), "沙盒目录只允许包含 PUBLISHED+OWNER 页面");
            assertEquals(UUID.fromString(ownerPageId), req.catalog().get(0).pageId());
            return new KnowledgeSandboxRuntimeClient.NavigateResult(
                    "SELECT_PAGES", "MATCHED", List.of(),
                    List.of(UUID.fromString(ownerPageId)), "命中停车收费说明",
                    "deepseek-flash", "cs-wiki-nav-v1");
        });
        when(sandboxRuntime.compose(any(), anyInt())).thenReturn(
                new KnowledgeSandboxRuntimeClient.ComposeResult(
                        "SUFFICIENT",
                        "地下车位每月 300 元。",
                        List.of(new KnowledgeSandboxRuntimeClient.ComposedSource(
                                "knowledge:" + ownerPageId + "#sec-1",
                                "停车收费说明",
                                "## 收费标准\n地下车位每月 300 元。",
                                versionId,
                                sectionId,
                                "sec-1",
                                List.of("收费标准"))),
                        "deepseek-flash",
                        "cs-answer-v2",
                        null));

        int convBefore = count("conversation");
        int msgBefore = count("message");
        int wiBefore = count("work_item");
        int gapBefore = count("knowledge_gap");
        int occBefore = count("knowledge_gap_occurrence");
        int runBefore = count("agent_run");
        int auditBefore = countSandboxAudits();

        JsonNode resp = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"我的手机号13800138000，请问地下停车费多少钱？\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("OWNER", resp.get("audience").asText());
        assertEquals("ANSWERED", resp.get("outcome").asText());
        assertEquals("FLAT", resp.get("catalogMode").asText());
        assertEquals(1, resp.get("totalPublishedPages").asInt());
        assertEquals("SUFFICIENT", resp.get("evidenceSufficiency").asText());
        assertEquals("地下车位每月 300 元。", resp.get("answerPreview").asText());
        assertTrue(resp.get("evidenceGatePassed").asBoolean());
        assertEquals(1, resp.get("sources").size());

        // 零业务副作用校验：6 张业务表行数零变化，恰新增 1 条脱敏审计事件
        assertEquals(convBefore, count("conversation"));
        assertEquals(msgBefore, count("message"));
        assertEquals(wiBefore, count("work_item"));
        assertEquals(gapBefore, count("knowledge_gap"));
        assertEquals(occBefore, count("knowledge_gap_occurrence"));
        assertEquals(runBefore, count("agent_run"));
        assertEquals(auditBefore + 1, countSandboxAudits());
        String auditContext = seed.queryForObject(
                "SELECT context::text FROM audit_event WHERE action = 'KNOWLEDGE_RETRIEVAL_SANDBOX_RUN' LIMIT 1",
                String.class);
        assertFalse(auditContext.contains("13800138000"), "沙盒审计事件中的问题摘要必须脱敏");
    }

    @Test
    @Order(2)
    void sandboxMultiAudienceEnforcesOutboundGateAndRunsProductionFaithfulPreview() throws Exception {
        createAndPublish("业主停车公开规定", "## 停车费\n地下车位 300 元/月",
                List.of(Map.of("audience", "OWNER")), true);
        createAndPublish("客服内部服务话术", "## 停车异议处理\n安抚业主后核对车位合同",
                List.of(Map.of("audience", "STAFF", "allowedRoles", List.of("ROLE-002"))), false);
        createAndPublish("经理专属内部财务", "## 停车收入对账\n仅经理内部查看",
                List.of(Map.of("audience", "STAFF")), false);
        String repairId = createAndPublish("电梯检修 SOP", "## 故障分级\n电梯异响先停梯检查",
                List.of(Map.of("audience", "REPAIR")), false);

        // 1. simulateRole 仅对 STAFF 合法
        JsonNode badRole = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"停车\",\"audience\":\"OWNER\",\"simulateRole\":\"ROLE-002\"}"))
                .andExpect(status().isBadRequest()).andReturn());
        assertEquals("VALIDATION_FAILED", badRole.get("code").asText());

        // 2. 非 OWNER 视角在 internal_wiki_outbound_enabled=false 时返回 403 且不消耗限流/审计
        seed.update("UPDATE knowledge_outbound_setting SET internal_wiki_outbound_enabled = FALSE");
        int auditsBefore = countSandboxAudits();
        for (String aud : List.of("STAFF", "REPAIR", "COLLECTION")) {
            JsonNode forbidden = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"停车\",\"audience\":\"" + aud + "\"}"))
                    .andExpect(status().isForbidden()).andReturn());
            assertEquals("EXTERNAL_SEND_DISABLED", forbidden.get("code").asText());
        }
        assertEquals(auditsBefore, countSandboxAudits(), "外发关闭拦截不得消耗沙盒限流配额");

        // 3. 开启内部外发：STAFF 视角按 simulateRole=ROLE-002 精确隔离（0 LLM 调用）
        seed.update("INSERT INTO knowledge_outbound_setting "
                        + "(tenant_id, community_id, curation_outbound_enabled, internal_wiki_outbound_enabled, version) "
                        + "VALUES (?, ?, FALSE, TRUE, 1) "
                        + "ON CONFLICT (tenant_id, community_id) DO UPDATE SET internal_wiki_outbound_enabled = TRUE",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));
        JsonNode staffRes = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"停车\",\"audience\":\"STAFF\",\"simulateRole\":\"ROLE-002\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("STAFF", staffRes.get("audience").asText());
        assertEquals("ROLE-002", staffRes.get("simulateRole").asText());
        assertEquals("MATCHED", staffRes.get("outcome").asText());
        assertEquals("STAFF_SEARCH", staffRes.get("catalogMode").asText());
        assertTrue(staffRes.get("answerPreview").isNull());
        assertTrue(staffRes.get("evidenceGatePassed").isNull());
        List<String> titles = new java.util.ArrayList<>();
        staffRes.get("matchedSections").forEach(s -> titles.add(s.get("title").asText()));
        assertTrue(titles.contains("业主停车公开规定"));
        assertTrue(titles.contains("客服内部服务话术"));
        assertFalse(titles.contains("经理专属内部财务"), "ROLE-002 沙盒模拟不得看到经理专属 STAFF 页");
        assertFalse(titles.contains("电梯检修 SOP"), "ROLE-002 沙盒模拟不得看到 REPAIR 页");

        // 4. REPAIR 视角走 SELECT_INTERNAL_PAGES 单步选页 + 章节预览，不套用客服试答
        when(sandboxRuntime.navigate(any(), anyInt())).thenReturn(
                new KnowledgeSandboxRuntimeClient.NavigateResult(
                        "SELECT_INTERNAL_PAGES", "MATCHED", List.of(),
                        List.of(UUID.fromString(repairId)),
                        "命中电梯检修 SOP", "deepseek-flash", "internal-wiki-nav-v1"));
        JsonNode repairRes = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"3号楼电梯异响\",\"audience\":\"REPAIR\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("REPAIR", repairRes.get("audience").asText());
        assertEquals("MATCHED", repairRes.get("outcome").asText());
        assertEquals("FLAT", repairRes.get("catalogMode").asText());
        assertTrue(repairRes.get("answerPreview").isNull());
        assertTrue(repairRes.get("evidenceGatePassed").isNull());
        assertEquals(1, repairRes.get("matchedSections").size());
        assertEquals("电梯检修 SOP", repairRes.get("matchedSections").get(0).get("title").asText());
        assertEquals(0, count("knowledge_gap"), "内部受众沙盒绝不得写入 knowledge_gap");
    }

    @Test
    @Order(3)
    void sandboxEnforcesPerMinuteRateLimitAndHandlesNoMatchWithoutWritingGap() throws Exception {
        createAndPublish("停车收费说明", "## 收费\n300 元/月",
                List.of(Map.of("audience", "OWNER")), true);
        when(sandboxRuntime.navigate(any(), anyInt())).thenReturn(
                new KnowledgeSandboxRuntimeClient.NavigateResult(
                        "SELECT_PAGES", "NO_MATCH", List.of(), List.of(),
                        "目录中无宠物相关说明", "deepseek-flash", "cs-wiki-nav-v1"));

        // 剩余配额用尽后触发 429（append-only 审计表可能已含前序用例记录）
        int alreadyUsed = countSandboxAudits();
        int remaining = Math.max(0, 6 - alreadyUsed);
        for (int i = 0; i < remaining; i++) {
            JsonNode res = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"小区能养大型犬吗\"}"))
                    .andExpect(status().isOk()).andReturn());
            assertEquals("NO_MATCH", res.get("outcome").asText());
        }
        assertEquals(0, count("knowledge_gap"), "沙盒 NO_MATCH 绝不得污染 knowledge_gap");

        JsonNode limited = readJson(mvc.perform(post(SANDBOX_PATH).with(xsrf(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"超限触发 429\"}"))
                .andExpect(status().isTooManyRequests()).andReturn());
        assertEquals("SANDBOX_RATE_LIMIT_EXCEEDED", limited.get("code").asText());
    }

    private String createAndPublish(String title, String content,
                                    List<Map<String, Object>> audiences, boolean confirmOwner) throws Exception {
        JsonNode created = readJson(mvc.perform(post("/api/v1/knowledge/articles")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", title, "content", content, "category", "测试",
                                "pageType", "FAQ", "audiences", audiences,
                                "confirmOwnerExposure", confirmOwner))))
                .andExpect(status().isCreated()).andReturn());
        String id = created.get("id").asText();
        mvc.perform(post("/api/v1/knowledge/articles/" + id + "/publish").with(xsrf(admin)))
                .andExpect(status().isOk());
        return id;
    }

    private int count(String table) {
        Integer n = seed.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }

    private int countSandboxAudits() {
        Integer n = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE action = 'KNOWLEDGE_RETRIEVAL_SANDBOX_RUN'",
                Integer.class);
        return n == null ? 0 : n;
    }

    private void seedAccount(String username, String password, String role) {
        UUID accountId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, "
                        + "password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                accountId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), username, "沙盒测试",
                passwordEncoder.encode(password));
        seed.update("INSERT INTO role_assignment (id, account_id, tenant_id, role) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), accountId, UUID.fromString(TENANT), role);
    }

    private Auth login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/internal/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        Cookie session = result.getResponse().getCookie("SESSION");
        assertNotNull(xsrf);
        assertNotNull(session);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor xsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        result.getResponse().setCharacterEncoding(StandardCharsets.UTF_8.name());
        return json.readTree(result.getResponse().getContentAsString());
    }

    private record Auth(String session, String xsrf) { }
}
