package com.propertyagent.server.knowledge;

import com.propertyagent.server.knowledge.support.KnowledgeWikiFixtures;
import com.propertyagent.server.knowledge.support.KnowledgeWikiFixtures.SeededPage;
import com.propertyagent.server.shared.ServiceAuthSigner;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 客服 Wiki 工具集成测试（P018 §5.2 / Ticket 02 验收 1、2、6）。
 *
 * <p>覆盖 {@code wiki-index}（受众裁剪、两级目录、预算降级、替代标记、额外字段拒绝、
 * Agent 类型白名单）与 {@code wiki-read-pages}（1～3 页、12,000 字截断、1 跳 ACTIVE
 * 同域摘要提示、停用页静默省略）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeWikiToolIntegrationTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) throws Exception {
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

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private UUID conversationId;
    private UUID runId;

    @BeforeEach
    void resetFixtures() throws Exception {
        seed.update("DELETE FROM knowledge_gap_occurrence");
        seed.update("DELETE FROM knowledge_gap");
        seed.update("DELETE FROM knowledge_link");
        seed.update("DELETE FROM knowledge_citation");
        seed.update("DELETE FROM knowledge_section");
        seed.update("DELETE FROM knowledge_article_audience");
        seed.update("UPDATE knowledge_article SET status = 'DRAFT', published_version_id = NULL");
        seed.update("DELETE FROM knowledge_article_version");
        seed.update("DELETE FROM knowledge_article");
        seed.update("DELETE FROM agent_run");
        conversationId = UUID.randomUUID();
        runId = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, UUID.randomUUID());
    }

    @Test
    void wikiIndex_returnsOnlyPublishedOwnerPagesWithSupersededMarker() throws Exception {
        SeededPage oldPolicy = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-old", "旧停车规定", "制度", "旧规定摘要", List.of("老规定"),
                "[\"适用范围\"]", "旧规定正文");
        SeededPage newPolicy = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-new", "新停车规定", "制度", "新规定摘要", List.of(),
                "[]", "新规定正文");
        KnowledgeWikiFixtures.seedLink(seed, TENANT_ID, COMMUNITY_ID, newPolicy.articleId(),
                oldPolicy.articleId(), "SUPERSEDES", "ACTIVE");
        SeededPage ownerPage = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-owner", "业主缴费说明", "缴费", "缴费摘要", List.of(),
                "[]", "缴费正文");
        SeededPage staffPage = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-staff", "内部作业指引", "STAFF", null, "内部", "内部摘要", List.of(),
                "[]", "内部正文");
        KnowledgeWikiFixtures.seedLink(seed, TENANT_ID, COMMUNITY_ID, staffPage.articleId(),
                ownerPage.articleId(), "SUPERSEDES", "ACTIVE");
        KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID, "page-draft", "草稿页",
                "DRAFT", "DRAFT", "OWNER", null, "草稿", "草稿摘要", List.of(), "[]", "草稿正文");
        KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID, "page-ro", "维修制度",
                "OWNER", null, "维修", "维修摘要", List.of(), "[]", "维修正文");

        JsonNode response = wikiIndex("{\"mode\":\"FLAT\"}");

        assertEquals("FLAT", response.path("mode").asText());
        assertEquals(4, response.path("totalPages").asInt(), "仅 PUBLISHED + OWNER 计入目录");
        List<String> titles = new ArrayList<>();
        response.path("pages").forEach(page -> titles.add(page.path("title").asText()));
        assertTrue(titles.contains("旧停车规定"));
        assertTrue(titles.contains("新停车规定"));
        assertTrue(titles.contains("业主缴费说明"));
        assertTrue(titles.contains("维修制度"));
        assertFalse(titles.contains("内部作业指引"), "STAFF 页面不得进入客服目录");
        assertFalse(titles.contains("草稿页"), "DRAFT 页面不得进入客服目录");

        JsonNode oldPage = findPage(response, oldPolicy.articleId());
        assertEquals(newPolicy.articleId().toString(), oldPage.path("supersededByPageId").asText(),
                "入向 ACTIVE SUPERSEDES 必须标注替代页");
        JsonNode paymentPage = findPage(response, ownerPage.articleId());
        assertTrue(paymentPage.path("supersededByPageId").isNull(),
                "STAFF 来源的 SUPERSEDES 不计入替代标记");
        assertEquals("制度", oldPage.path("category").asText());
        assertEquals("旧规定摘要", oldPage.path("summary").asText());
        assertEquals("老规定", oldPage.path("aliases").get(0).asText());
        assertEquals(1, oldPage.path("headings").size());
    }

    @Test
    void wikiIndex_rejectsAudienceTenantAndUnknownFields() throws Exception {
        for (String body : List.of(
                "{\"mode\":\"FLAT\",\"audience\":\"OWNER\"}",
                "{\"mode\":\"FLAT\",\"tenantId\":\"" + TENANT_ID + "\"}",
                "{\"mode\":\"FLAT\",\"status\":\"PUBLISHED\"}",
                "{\"mode\":\"FLAT\",\"role\":\"ROLE-001\"}")) {
            JsonNode error = wikiIndexExpecting(400, body);
            assertEquals("INVALID_TOOL_ARGUMENT", error.path("code").asText());
        }
    }

    @Test
    void wikiIndex_overBudgetReturnsCategoriesRequired() throws Exception {
        // aliases 不受 300 字摘要限制：3 页 × 60 个 100 字别名即可超出 12,000 字符目录预算。
        List<String> aliases = new ArrayList<>();
        for (int index = 0; index < 60; index++) {
            aliases.add("别名".repeat(50) + index);
        }
        for (int index = 0; index < 3; index++) {
            KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                    "page-big-" + index, "超预算页" + index, "制度", "摘要" + index, aliases,
                    "[]", "正文" + index);
        }

        JsonNode response = wikiIndex("{\"mode\":\"FLAT\"}");

        assertEquals("CATEGORIES_REQUIRED", response.path("mode").asText());
        assertEquals(3, response.path("totalPages").asInt());
        assertTrue(response.path("pages").isMissingNode() || response.path("pages").isEmpty());
        assertEquals(1, response.path("categories").size());
        assertEquals("制度", response.path("categories").get(0).path("category").asText());
        assertEquals(3, response.path("categories").get(0).path("pageCount").asInt());

        JsonNode categoryPages = wikiIndex("{\"mode\":\"CATEGORY_PAGES\",\"category\":\"制度\"}");
        assertEquals("CATEGORY_PAGES", categoryPages.path("mode").asText());
        assertEquals(3, categoryPages.path("totalPages").asInt());
        assertEquals(3, categoryPages.path("pages").size());
    }

    @Test
    void wikiIndex_over150PagesReturnsCategoriesRequired() throws Exception {
        seedManyPages(151);

        JsonNode response = wikiIndex("{\"mode\":\"FLAT\"}");

        assertEquals("CATEGORIES_REQUIRED", response.path("mode").asText());
        assertEquals(151, response.path("totalPages").asInt());
        assertEquals(151, response.path("categories").get(0).path("pageCount").asInt());
    }

    @Test
    void wikiIndex_categoryPagesRequiresCategoryAndFilters() throws Exception {
        KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID, "page-a", "制度页",
                "制度", "摘要", List.of(), "[]", "正文");
        KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID, "page-b", "缴费页",
                "缴费", "摘要", List.of(), "[]", "正文");

        JsonNode missing = wikiIndexExpecting(400, "{\"mode\":\"CATEGORY_PAGES\"}");
        assertEquals("INVALID_TOOL_ARGUMENT", missing.path("code").asText());

        JsonNode filtered = wikiIndex("{\"mode\":\"CATEGORY_PAGES\",\"category\":\"缴费\"}");
        assertEquals(1, filtered.path("totalPages").asInt());
        assertEquals("缴费页", filtered.path("pages").get(0).path("title").asText());

        JsonNode explicitCategories = wikiIndex("{\"mode\":\"CATEGORIES\"}");
        assertEquals("CATEGORIES_REQUIRED", explicitCategories.path("mode").asText());
        assertEquals(2, explicitCategories.path("categories").size());
    }

    @Test
    void wikiReadPages_returnsSectionsAndOneHopActiveHints() throws Exception {
        SeededPage oldPolicy = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-old", "旧停车规定", "制度", "旧规定摘要", List.of(), "[]", "旧规定正文");
        SeededPage newPolicy = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-new", "新停车规定", "制度", "新规定摘要", List.of(), "[]", "新规定正文");
        SeededPage prerequisite = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-pre", "停车基础说明", "制度", "前置摘要", List.of(), "[]", "前置正文");
        SeededPage proposed = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-proposed", "未生效提案", "制度", "提案摘要", List.of(), "[]", "提案正文");
        SeededPage staffTarget = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-staff", "内部替代页", "STAFF", null, "内部", "内部摘要", List.of(), "[]", "内部正文");
        KnowledgeWikiFixtures.seedLink(seed, TENANT_ID, COMMUNITY_ID, newPolicy.articleId(),
                oldPolicy.articleId(), "SUPERSEDES", "ACTIVE");
        KnowledgeWikiFixtures.seedLink(seed, TENANT_ID, COMMUNITY_ID, oldPolicy.articleId(),
                prerequisite.articleId(), "PREREQUISITE", "ACTIVE");
        KnowledgeWikiFixtures.seedLink(seed, TENANT_ID, COMMUNITY_ID, proposed.articleId(),
                oldPolicy.articleId(), "SUPERSEDES", "PROPOSED");
        KnowledgeWikiFixtures.seedLink(seed, TENANT_ID, COMMUNITY_ID, staffTarget.articleId(),
                oldPolicy.articleId(), "SUPERSEDES", "ACTIVE");

        JsonNode response = wikiReadPages(List.of(oldPolicy.articleId()));

        assertEquals(1, response.path("pages").size());
        JsonNode page = response.path("pages").get(0);
        assertEquals(oldPolicy.articleId().toString(), page.path("pageId").asText());
        assertEquals(oldPolicy.versionId().toString(), page.path("versionId").asText());
        assertEquals(1, page.path("sections").size());
        JsonNode section = page.path("sections").get(0);
        assertEquals(oldPolicy.sections().get(0).sectionId().toString(), section.path("sectionId").asText());
        assertEquals("sec-1", section.path("anchor").asText());
        assertEquals("旧规定正文", section.path("content").asText());
        assertFalse(response.path("truncated").asBoolean());

        List<String> hints = new ArrayList<>();
        page.path("linkedHints").forEach(hint -> hints.add(hint.path("relation").asText()
                + ":" + hint.path("targetPageId").asText()));
        assertEquals(2, hints.size(), "只保留 1 跳 ACTIVE 同域提示: " + hints);
        assertTrue(hints.contains("SUPERSEDES:" + newPolicy.articleId()));
        assertTrue(hints.contains("PREREQUISITE:" + prerequisite.articleId()));
        page.path("linkedHints").forEach(hint ->
                assertTrue(hint.path("summary").asText().length() <= 300, "提示摘要必须 ≤300 字"));
    }

    @Test
    void wikiReadPages_truncatesAt12000Chars() throws Exception {
        SeededPage huge = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-huge", "超长制度", "制度", "摘要", List.of(), "[]",
                "甲".repeat(8000), "乙".repeat(8000));

        JsonNode response = wikiReadPages(List.of(huge.articleId()));

        assertTrue(response.path("truncated").asBoolean(), "超出 12,000 字必须标记 truncated");
        int total = 0;
        JsonNode page = response.path("pages").get(0);
        total += page.path("title").asText().length() + page.path("category").asText().length();
        for (JsonNode section : page.path("sections")) {
            total += section.path("content").asText().length()
                    + section.path("anchor").asText().length();
            for (JsonNode heading : section.path("headingPath")) {
                total += heading.asText().length();
            }
        }
        for (JsonNode hint : page.path("linkedHints")) {
            total += hint.path("targetTitle").asText().length()
                    + hint.path("summary").asText().length();
        }
        int finalTotal = total;
        assertTrue(finalTotal <= 12_000, "返回字段字符总量不得超过 12,000，实际 " + finalTotal);
        assertTrue(finalTotal > 11_800, "预算应被用满后截断，实际 " + finalTotal);
    }

    @Test
    void wikiReadPages_omitsDisabledOrOutOfScopePages() throws Exception {
        SeededPage disabled = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-disabled", "已停用制度", "制度", "摘要", List.of(), "[]", "正文");
        SeededPage staff = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "page-staff", "内部页", "STAFF", null, "内部", "摘要", List.of(), "[]", "正文");
        seed.update("UPDATE knowledge_article SET status = 'DISABLED', published_version_id = NULL"
                + " WHERE id = ?", disabled.articleId());

        JsonNode response = wikiReadPages(List.of(disabled.articleId(), staff.articleId()));

        assertEquals(0, response.path("pages").size(), "停用/非受众页静默省略");
        assertFalse(response.path("truncated").asBoolean());
    }

    @Test
    void wikiReadPages_rejectsInvalidPageIdsAndUnknownFields() throws Exception {
        for (String body : List.of(
                "{\"pageIds\":[]}",
                "{\"pageIds\":[\"" + UUID.randomUUID() + "\",\"" + UUID.randomUUID()
                        + "\",\"" + UUID.randomUUID() + "\",\"" + UUID.randomUUID() + "\"]}",
                "{\"pageIds\":[\"" + UUID.randomUUID() + "\"],\"audience\":\"OWNER\"}",
                "{\"pageIds\":[\"not-a-uuid\"]}")) {
            JsonNode error = wikiReadPagesExpecting(400, body);
            assertEquals("INVALID_TOOL_ARGUMENT", error.path("code").asText());
        }
    }

    @Test
    void wikiTools_returnSkippedWhenInternalOutboundDisabled_andIsolateRepairAndCollectionWhenEnabled()
            throws Exception {
        SeededPage ownerPage = KnowledgeWikiFixtures.seedOwnerPage(seed, TENANT_ID, COMMUNITY_ID,
                "p3-owner", "业主公开页", "公告", "业主摘要", List.of(), "[]", "业主正文");
        SeededPage repairPage1 = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "p3-repair-1", "电梯故障排查 SOP", "REPAIR", null, "维修", "维修摘要1", List.of(), "[]",
                "R".repeat(3_200));
        SeededPage repairPage2 = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "p3-repair-2", "水管漏水派单指引", "REPAIR", null, "维修", "维修摘要2", List.of(), "[]",
                "W".repeat(3_200));
        SeededPage repairPage3 = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "p3-repair-3", "门禁检修规范", "REPAIR", null, "维修", "维修摘要3", List.of(), "[]",
                "D".repeat(500));
        SeededPage collectionPage = KnowledgeWikiFixtures.seedPage(seed, TENANT_ID, COMMUNITY_ID,
                "p3-collection", "催缴异议合规口径", "COLLECTION", null, "财务", "催缴摘要", List.of(), "[]",
                "催缴严禁承诺减免或修改账单");

        UUID workOrderRun = insertRun("WORK_ORDER");
        UUID collectionRun = insertRun("COLLECTION");

        // 默认 internal_wiki_outbound_enabled = false：返回 200 SKIPPED，不抛 403 告警风暴
        seed.update("UPDATE knowledge_outbound_setting SET internal_wiki_outbound_enabled = FALSE "
                + "WHERE tenant_id = ? AND community_id = ?", TENANT_ID, COMMUNITY_ID);
        JsonNode woSkipped = wikiIndexExpecting(200, "{\"mode\":\"FLAT\"}", workOrderRun);
        assertEquals("SKIPPED", woSkipped.path("mode").asText());
        assertEquals("INTERNAL_WIKI_OUTBOUND_DISABLED", woSkipped.path("skippedReason").asText());
        assertEquals(0, woSkipped.path("totalPages").asInt());
        JsonNode colReadSkipped = wikiReadPagesExpecting(200,
                "{\"pageIds\":[\"" + collectionPage.articleId() + "\"]}", collectionRun);
        assertEquals(0, colReadSkipped.path("pages").size());
        assertEquals("INTERNAL_WIKI_OUTBOUND_DISABLED", colReadSkipped.path("skippedReason").asText());

        // 开启 internal_wiki_outbound_enabled = true：严格按 agentType 隔离受众与预算（2 页 / 4,000 字）
        seed.update("INSERT INTO knowledge_outbound_setting "
                        + "(tenant_id, community_id, curation_outbound_enabled, internal_wiki_outbound_enabled, version) "
                        + "VALUES (?, ?, FALSE, TRUE, 1) "
                        + "ON CONFLICT (tenant_id, community_id) DO UPDATE SET internal_wiki_outbound_enabled = TRUE",
                TENANT_ID, COMMUNITY_ID);

        JsonNode woIndex = wikiIndexExpecting(200, "{\"mode\":\"FLAT\"}", workOrderRun);
        assertEquals("FLAT", woIndex.path("mode").asText());
        assertEquals(3, woIndex.path("totalPages").asInt());
        java.util.Set<String> woIds = new java.util.HashSet<>();
        woIndex.path("pages").forEach(p -> woIds.add(p.path("pageId").asText()));
        assertTrue(woIds.contains(repairPage1.articleId().toString()));
        assertFalse(woIds.contains(ownerPage.articleId().toString()), "WORK_ORDER 不得看到 OWNER 页");
        assertFalse(woIds.contains(collectionPage.articleId().toString()), "WORK_ORDER 不得看到 COLLECTION 页");

        // 维修/追缴仅允许 FLAT（拒绝 CATEGORIES）且最多 2 页
        JsonNode badMode = wikiIndexExpecting(400, "{\"mode\":\"CATEGORIES\"}", workOrderRun);
        assertEquals("INVALID_TOOL_ARGUMENT", badMode.path("code").asText());
        JsonNode tooMany = wikiReadPagesExpecting(400,
                "{\"pageIds\":[\"" + repairPage1.articleId() + "\",\"" + repairPage2.articleId()
                        + "\",\"" + repairPage3.articleId() + "\"]}", workOrderRun);
        assertEquals("INVALID_TOOL_ARGUMENT", tooMany.path("code").asText());

        // 维修读取 2 页总字符受 4,000 字硬截断保护
        JsonNode woRead = wikiReadPagesExpecting(200,
                "{\"pageIds\":[\"" + repairPage1.articleId() + "\",\"" + repairPage2.articleId() + "\"]}",
                workOrderRun);
        assertTrue(woRead.path("truncated").asBoolean(), "维修读页超 4,000 字必须截断");
        int totalChars = 0;
        for (JsonNode page : woRead.path("pages")) {
            totalChars += page.path("title").asText().length() + page.path("category").asText().length();
            for (JsonNode sec : page.path("sections")) {
                totalChars += sec.path("anchor").asText().length()
                        + sec.path("heading").asText().length()
                        + sec.path("content").asText().length();
            }
        }
        assertTrue(totalChars <= 4_000, "维修总字符不得超过 4,000，实际 " + totalChars);

        // 追缴只见 COLLECTION 页
        JsonNode colIndex = wikiIndexExpecting(200, "{\"mode\":\"FLAT\"}", collectionRun);
        assertEquals("FLAT", colIndex.path("mode").asText());
        assertEquals(1, colIndex.path("totalPages").asInt());
        assertEquals(collectionPage.articleId().toString(),
                colIndex.path("pages").get(0).path("pageId").asText());
    }

    // ---------- 辅助 ----------

    private JsonNode wikiIndex(String body) throws Exception {
        return readJson(postTool("/internal/agent-tools/wiki-index", body, runId));
    }

    private JsonNode wikiIndexExpecting(int status, String body) throws Exception {
        return wikiIndexExpecting(status, body, runId);
    }

    private JsonNode wikiIndexExpecting(int status, String body, UUID agentRunId) throws Exception {
        var response = postTool("/internal/agent-tools/wiki-index", body, agentRunId);
        assertEquals(status, response.getStatus(), response.getContentAsString());
        return readJson(response);
    }

    private JsonNode wikiReadPages(List<UUID> pageIds) throws Exception {
        StringBuilder body = new StringBuilder("{\"pageIds\":[");
        for (int index = 0; index < pageIds.size(); index++) {
            if (index > 0) {
                body.append(',');
            }
            body.append('"').append(pageIds.get(index)).append('"');
        }
        body.append("]}");
        return readJson(postTool("/internal/agent-tools/wiki-read-pages", body.toString(), runId));
    }

    private JsonNode wikiReadPagesExpecting(int status, String body) throws Exception {
        return wikiReadPagesExpecting(status, body, runId);
    }

    private JsonNode wikiReadPagesExpecting(int status, String body, UUID agentRunId) throws Exception {
        var response = postTool("/internal/agent-tools/wiki-read-pages", body, agentRunId);
        assertEquals(status, response.getStatus(), response.getContentAsString());
        return readJson(response);
    }

    private org.springframework.mock.web.MockHttpServletResponse postTool(String path, String body,
                                                                        UUID agentRunId) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bytes);
        return mockMvc.perform(post(path)
                        .header("X-Agent-Run-Id", agentRunId.toString())
                        .header("X-Service-Id", headers.get("X-Service-Id"))
                        .header("X-Timestamp", headers.get("X-Timestamp"))
                        .header("X-Nonce", headers.get("X-Nonce"))
                        .header("X-Body-Hash", headers.get("X-Body-Hash"))
                        .header("Authorization", headers.get("Authorization"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bytes))
                .andReturn().getResponse();
    }

    private JsonNode readJson(org.springframework.mock.web.MockHttpServletResponse response)
            throws Exception {
        return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private static JsonNode findPage(JsonNode response, UUID pageId) {
        for (JsonNode page : response.path("pages")) {
            if (pageId.toString().equals(page.path("pageId").asText())) {
                return page;
            }
        }
        throw new AssertionError("目录中缺少页面 " + pageId);
    }

    private UUID insertRun(String agentType) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,
                    status, payload_version, payload, registration_key)
                VALUES (?, ?, ?, ?, ?, 'QUEUED', 'agent-run-v1', '{}'::jsonb, ?)
                """, UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, id, agentType, "fixture:" + id);
        return id;
    }

    /** 批量写入 N 页（同一分类），用于 150 页预算分支。 */
    private void seedManyPages(int count) throws Exception {
        List<Object[]> articles = new ArrayList<>();
        List<Object[]> versions = new ArrayList<>();
        List<Object[]> audiences = new ArrayList<>();
        List<Object[]> sections = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            UUID articleId = UUID.randomUUID();
            UUID versionId = UUID.randomUUID();
            String title = "批量制度" + index;
            articles.add(new Object[]{articleId, TENANT_ID, COMMUNITY_ID, "bulk-" + index, title});
            versions.add(new Object[]{versionId, TENANT_ID, COMMUNITY_ID, articleId, title});
            audiences.add(new Object[]{TENANT_ID, COMMUNITY_ID, articleId});
            sections.add(new Object[]{UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, versionId});
        }
        seed.batchUpdate("""
                INSERT INTO knowledge_article (id, tenant_id, community_id, slug, title, content,
                    category, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, '正文', '制度', 'DRAFT', 1, NOW(), NOW())
                """, articles);
        seed.batchUpdate("""
                INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id,
                    version_no, title, summary, aliases, category, content_md, headings_json,
                    content_hash, status, source_kind)
                VALUES (?, ?, ?, ?, 1, ?, '摘要', '{}', '制度', '正文', '[]'::jsonb, ?, 'PUBLISHED', 'MANUAL')
                """, versions.stream().map(row -> new Object[]{row[0], row[1], row[2], row[3], row[4],
                "a".repeat(64)}).toList());
        seed.batchUpdate("""
                INSERT INTO knowledge_article_audience (tenant_id, community_id, article_id, audience,
                    allowed_roles)
                VALUES (?, ?, ?, 'OWNER', NULL)
                """, audiences);
        seed.batchUpdate("""
                INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal,
                    heading, heading_path, anchor, content, char_count, content_hash, created_at)
                VALUES (?, ?, ?, ?, 1, '章节1', '{章节1}', 'sec-1', '正文', 2, ?, NOW())
                """, sections.stream().map(row -> new Object[]{row[0], row[1], row[2], row[3],
                "a".repeat(64)}).toList());
        seed.update("""
                UPDATE knowledge_article a
                   SET status = 'PUBLISHED', published_version_id = v.id, published_at = NOW()
                  FROM knowledge_article_version v
                 WHERE v.tenant_id = a.tenant_id AND v.community_id = a.community_id
                   AND v.article_id = a.id AND a.slug LIKE 'bulk-%'
                """);
        Long seeded = seed.queryForObject(
                "SELECT count(*) FROM knowledge_article WHERE slug LIKE 'bulk-%'", Long.class);
        assertEquals((long) count, seeded, "批量夹具必须落库全部页面");
    }
}
