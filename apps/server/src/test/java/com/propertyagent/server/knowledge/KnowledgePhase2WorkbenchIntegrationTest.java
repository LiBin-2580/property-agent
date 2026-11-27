package com.propertyagent.server.knowledge;

import com.propertyagent.server.knowledge.api.KnowledgeGapService;
import com.propertyagent.server.knowledge.application.KnowledgeCurationRuntimeClient;
import com.propertyagent.server.knowledge.application.KnowledgeCurationWorker;
import com.propertyagent.server.shared.TenantContext;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P018 Phase 2 T01（TEST-KB-006 / TEST-KB-007）：轻量树、修订版回滚、双向链接与知识缺口闭环。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgePhase2WorkbenchIntegrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";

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
        registry.add("app.knowledge.curation.daily-limit", () -> "20");
        registry.add("app.knowledge.curation.worker-initial-delay-ms", () -> "3600000");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private KnowledgeGapService gapService;
    @Autowired private KnowledgeCurationWorker worker;
    @MockitoBean private KnowledgeCurationRuntimeClient runtime;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private Auth admin;
    private Auth customerService;
    private UUID adminId;

    @BeforeEach
    void setUp() throws Exception {
        reset(runtime);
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
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = FALSE "
                + "WHERE tenant_id = ? AND community_id = ?",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));

        adminId = seedAccount("p2_admin", "Admin@2026!", "ROLE-001");
        seedAccount("p2_cs", "Cs@2026!", "ROLE-002");
        admin = login("p2_admin", "Admin@2026!");
        customerService = login("p2_cs", "Cs@2026!");
    }

    @Test
    void treeRespectsActiveRoleVisibilityAndHidesWorkingStatusForNonManagers() throws Exception {
        String ownerPub = createArticle(admin, "停车收费说明", "# 收费\n每月 300 元", "停车", "FAQ",
                List.of(Map.of("audience", "OWNER")), true, null);
        publishArticle(admin, ownerPub);
        // 编辑已发布页，产生 DRAFT 工作草稿：经理可见 workingVersionStatus=DRAFT，ROLE-002 必须置 null
        updateArticle(admin, ownerPub, "停车收费说明（草稿修订）", "# 收费\n每月 350 元", "停车");

        String staffOnlyPub = createArticle(admin, "经理内部预案", "仅经理可见", "内部", "SOP",
                List.of(Map.of("audience", "STAFF")), false, null);
        publishArticle(admin, staffOnlyPub);

        String csStaffPub = createArticle(admin, "客服话术规范", "客服可见内部页", "内部", "SOP",
                List.of(Map.of("audience", "STAFF", "allowedRoles", List.of("ROLE-002"))), false, null);
        publishArticle(admin, csStaffPub);

        String pureDraft = createArticle(admin, "未发布草稿", "草稿正文", "停车", "FAQ",
                List.of(Map.of("audience", "OWNER")), true, null);

        JsonNode adminTree = readJson(mvc.perform(get("/api/v1/knowledge/tree").with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(4, adminTree.get("total").asInt());
        assertFalse(adminTree.get("truncated").asBoolean());
        JsonNode ownerNodeForAdmin = findNode(adminTree.get("items"), ownerPub);
        assertNotNull(ownerNodeForAdmin);
        assertEquals("DRAFT", ownerNodeForAdmin.get("workingVersionStatus").asText());
        assertNotNull(findNode(adminTree.get("items"), pureDraft));

        JsonNode csTree = readJson(mvc.perform(get("/api/v1/knowledge/tree").with(xsrf(customerService)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, csTree.get("total").asInt());
        JsonNode ownerNodeForCs = findNode(csTree.get("items"), ownerPub);
        assertNotNull(ownerNodeForCs);
        assertTrue(ownerNodeForCs.get("workingVersionStatus").isNull(), "非经理不得看到工作草稿状态");
        assertNotNull(findNode(csTree.get("items"), csStaffPub));
        assertNull(findNode(csTree.get("items"), staffOnlyPub), "ROLE-002 不可见仅经理 STAFF 页");
        assertNull(findNode(csTree.get("items"), pureDraft), "ROLE-002 不可见草稿页");

        JsonNode csDraftFilter = readJson(mvc.perform(
                        get("/api/v1/knowledge/tree").param("status", "DRAFT").with(xsrf(customerService)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, csDraftFilter.get("total").asInt());
    }

    @Test
    void revisionHistoryAndRollbackPreserveAudiencesAndArchivedCitationsAndRespectLocks() throws Exception {
        String articleId = createArticle(admin, "物业费标准", "## 收费\n2.5 元每平米", "缴费", "POLICY",
                List.of(Map.of("audience", "OWNER")), true, null);
        publishArticle(admin, articleId);

        // 为 v1 挂载一条已过 90 天清理的来源引用（verified=false，模拟历史已发布但原件已归档）
        UUID v1Id = UUID.fromString(readJson(mvc.perform(
                        get("/api/v1/knowledge/articles/" + articleId + "/revisions").with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn()).get(0).get("id").asText());
        UUID archivedSourceId = UUID.randomUUID();
        seed.update("""
                INSERT INTO knowledge_source_document
                    (id, tenant_id, community_id, source_format, extracted_text, imported_by, imported_at, cleanup_status)
                VALUES (?, ?, ?, 'text', NULL, ?, now(), 'NOT_APPLICABLE')
                """, archivedSourceId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), adminId);
        seed.update("""
                INSERT INTO knowledge_citation
                    (id, tenant_id, community_id, version_id, source_type, source_ref_id, source_ref_text, quote, verified)
                VALUES (?, ?, ?, ?, 'IMPORT_DOCUMENT', ?, '归档制度原件', '2.5 元每平米', FALSE)
                """, UUID.randomUUID(), UUID.fromString(TENANT), UUID.fromString(COMMUNITY), v1Id, archivedSourceId);

        // 发布 v2，使 v1 成为 SUPERSEDED
        updateArticle(admin, articleId, "物业费标准 V2", "## 收费\n3.0 元每平米", "缴费");
        publishArticle(admin, articleId);

        // 收回 OWNER 受众为仅 STAFF（验证回滚到 v1 不会静默重新暴露 OWNER）
        mvc.perform(put("/api/v1/knowledge/articles/" + articleId + "/audiences")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "audiences", List.of(Map.of("audience", "STAFF")),
                                "confirmOwnerExposure", false))))
                .andExpect(status().isOk());

        // ROLE-002 访问历史/回滚全部 403
        mvc.perform(get("/api/v1/knowledge/articles/" + articleId + "/revisions").with(xsrf(customerService)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/revisions/" + v1Id + "/rollback")
                        .with(xsrf(customerService)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"PUBLISH\"}"))
                .andExpect(status().isForbidden());

        // 先构造一个活跃 DRAFT，验证回滚被 409 WORKING_REVISION_EXISTS 阻断
        updateArticle(admin, articleId, "物业费草稿 V3", "## 收费\n待定", "缴费");
        JsonNode blocked = readJson(mvc.perform(
                        post("/api/v1/knowledge/articles/" + articleId + "/revisions/" + v1Id + "/rollback")
                                .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                                .content("{\"mode\":\"PUBLISH\",\"reason\":\"误发回退\"}"))
                .andExpect(status().isConflict()).andReturn());
        assertEquals("WORKING_REVISION_EXISTS", blocked.get("code").asText());

        // 丢弃草稿后执行回滚并发布（mode=PUBLISH）
        mvc.perform(delete("/api/v1/knowledge/articles/" + articleId + "/working-revision").with(xsrf(admin)))
                .andExpect(status().isNoContent());
        JsonNode beforeRollback = readJson(mvc.perform(
                        get("/api/v1/knowledge/articles/" + articleId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        long lockBefore = Long.parseLong(beforeRollback.get("version").asText());

        JsonNode rolledBack = readJson(mvc.perform(
                        post("/api/v1/knowledge/articles/" + articleId + "/revisions/" + v1Id + "/rollback")
                                .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                                .content("{\"mode\":\"PUBLISH\",\"reason\":\"恢复 2.5 元旧标准\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("物业费标准", rolledBack.get("title").asText());
        assertEquals("PUBLISHED", rolledBack.get("status").asText());
        assertEquals(lockBefore + 1, Long.parseLong(rolledBack.get("version").asText()));
        // 受众仍为 STAFF（绝不回滚恢复 OWNER）
        assertEquals(1, rolledBack.get("audiences").size());
        assertEquals("STAFF", rolledBack.get("audiences").get(0).get("audience").asText());

        // 新发布修订版详情包含 ROLLBACK 来源、parentVersionId=v1Id、原样复制的历史引用
        String newPubId = rolledBack.get("publishedVersionId").asText();
        JsonNode detail = readJson(mvc.perform(
                        get("/api/v1/knowledge/articles/" + articleId + "/revisions/" + newPubId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("ROLLBACK", detail.get("sourceKind").asText());
        assertEquals(v1Id.toString(), detail.get("parentVersionId").asText());
        assertEquals(1, detail.get("citations").size());
        assertEquals("2.5 元每平米", detail.get("citations").get(0).get("quote").asText());

        // 回滚为草稿（mode=DRAFT）不递增 Lock Version
        long lockAfterPublish = Long.parseLong(rolledBack.get("version").asText());
        JsonNode draftRollback = readJson(mvc.perform(
                        post("/api/v1/knowledge/articles/" + articleId + "/revisions/" + v1Id + "/rollback")
                                .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                                .content("{\"mode\":\"DRAFT\",\"reason\":\"基于旧版再编辑\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(lockAfterPublish, Long.parseLong(draftRollback.get("version").asText()));
        assertEquals("DRAFT", draftRollback.get("workingVersionStatus").asText());

        // 停用后从历史 SUPERSEDED 回滚发布恢复为 PUBLISHED
        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/disable").with(xsrf(admin)))
                .andExpect(status().isOk());
        JsonNode recovered = readJson(mvc.perform(
                        post("/api/v1/knowledge/articles/" + articleId + "/revisions/" + v1Id + "/rollback")
                                .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                                .content("{\"mode\":\"PUBLISH\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PUBLISHED", recovered.get("status").asText());
    }

    @Test
    void bidirectionalLinksCyclePreventionReactivationAndNonManagerPeerIsolation() throws Exception {
        String a = createArticle(admin, "新停车制度", "新制度正文", "停车", "POLICY",
                List.of(Map.of("audience", "OWNER")), true, null);
        String b = createArticle(admin, "旧停车制度", "旧制度正文", "停车", "POLICY",
                List.of(Map.of("audience", "OWNER")), true, null);
        String c = createArticle(admin, "内部财务制度", "仅经理可见", "财务", "POLICY",
                List.of(Map.of("audience", "STAFF")), false, null);
        String draftPeer = createArticle(admin, "筹备中制度", "草稿正文", "停车", "POLICY",
                List.of(Map.of("audience", "OWNER")), true, null);
        publishArticle(admin, a);
        publishArticle(admin, b);
        publishArticle(admin, c);

        // A SUPERSEDES B, B SUPERSEDES C → C SUPERSEDES A 必须成环 409 LINK_CYCLE_CONFLICT
        JsonNode ab = readJson(mvc.perform(post("/api/v1/knowledge/articles/" + a + "/links")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("toArticleId", b, "relation", "SUPERSEDES"))))
                .andExpect(status().isCreated()).andReturn());
        mvc.perform(post("/api/v1/knowledge/articles/" + b + "/links")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("toArticleId", c, "relation", "SUPERSEDES"))))
                .andExpect(status().isCreated());
        JsonNode cycle = readJson(mvc.perform(post("/api/v1/knowledge/articles/" + c + "/links")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("toArticleId", a, "relation", "SUPERSEDES"))))
                .andExpect(status().isConflict()).andReturn());
        assertEquals("LINK_CYCLE_CONFLICT", cycle.get("code").asText());

        // 允许 ROLE-001 对 DRAFT 对端预连，也连一个仅经理可见的 C
        mvc.perform(post("/api/v1/knowledge/articles/" + a + "/links")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("toArticleId", draftPeer, "relation", "RELATED"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/knowledge/articles/" + a + "/links")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("toArticleId", c, "relation", "SEE_ALSO"))))
                .andExpect(status().isCreated());

        // 模拟一条 AI PROPOSED 链接：拒绝置 REJECTED，再手动新建同键自动翻回 ACTIVE
        UUID proposedId = UUID.randomUUID();
        seed.update("""
                INSERT INTO knowledge_link
                    (id, tenant_id, community_id, from_article_id, to_article_id, relation, status)
                VALUES (?, ?, ?, ?, ?, 'PREREQUISITE', 'PROPOSED')
                """, proposedId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY),
                UUID.fromString(a), UUID.fromString(b));
        mvc.perform(post("/api/v1/knowledge/articles/" + a + "/links/" + proposedId + "/reject")
                        .with(xsrf(admin)))
                .andExpect(status().isNoContent());
        String statusAfterReject = seed.queryForObject(
                "SELECT status FROM knowledge_link WHERE id = ?", String.class, proposedId);
        assertEquals("REJECTED", statusAfterReject);

        JsonNode reactivated = readJson(mvc.perform(post("/api/v1/knowledge/articles/" + a + "/links")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "toArticleId", b, "relation", "PREREQUISITE", "label", "前置阅读"))))
                .andExpect(status().isCreated()).andReturn());
        assertEquals(proposedId.toString(), reactivated.get("id").asText());
        assertEquals("ACTIVE", reactivated.get("status").asText());

        // ROLE-002 查看 A 的链接：只能看到对端同样可见的 B（隐藏草稿对端 draftPeer 与仅经理可见的 C）
        JsonNode csLinks = readJson(mvc.perform(get("/api/v1/knowledge/articles/" + a + "/links")
                        .with(xsrf(customerService)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, csLinks.get("outgoing").size(), "仅见指向 B 的 2 条 ACTIVE 链接");
        for (JsonNode item : csLinks.get("outgoing")) {
            assertEquals(b, item.get("peer").get("id").asText());
        }
        // B 的入向反链包含 A
        JsonNode bLinks = readJson(mvc.perform(get("/api/v1/knowledge/articles/" + b + "/links")
                        .with(xsrf(customerService)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, bLinks.get("incoming").size());

        // 物理删除 ACTIVE 链接
        mvc.perform(delete("/api/v1/knowledge/articles/" + a + "/links/" + ab.get("id").asText())
                        .with(xsrf(admin)))
                .andExpect(status().isNoContent());
        Integer remaining = seed.queryForObject(
                "SELECT count(*) FROM knowledge_link WHERE id = ?", Integer.class,
                UUID.fromString(ab.get("id").asText()));
        assertEquals(0, remaining);
    }

    @Test
    void knowledgeGapReopenOnRecurrenceAndManualDisposition() throws Exception {
        UUID t = UUID.fromString(TENANT);
        UUID c = UUID.fromString(COMMUNITY);
        assertTrue(gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "NO_MATCH", "电动汽车充电桩怎么申请")));
        assertTrue(gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "NO_MATCH", "附近哪家面馆好吃")));

        // ROLE-002 访问缺口中心 403
        mvc.perform(get("/api/v1/knowledge/gaps").with(xsrf(customerService)))
                .andExpect(status().isForbidden());

        JsonNode page = readJson(mvc.perform(get("/api/v1/knowledge/gaps").with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(2, page.get("total").asInt());
        String chargeGapId = findGapId(page.get("items"), "充电桩");
        String noodleGapId = findGapId(page.get("items"), "面馆");

        // 忽略「面馆」缺口：复发时保持 IGNORED，计数加 1
        mvc.perform(post("/api/v1/knowledge/gaps/" + noodleGapId + "/ignore").with(xsrf(admin)))
                .andExpect(status().isNoContent());
        assertTrue(gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "NO_MATCH", "附近哪家面馆好吃")));
        Map<String, Object> noodleRow = seed.queryForMap(
                "SELECT status, occurrence_count FROM knowledge_gap WHERE id = ?", UUID.fromString(noodleGapId));
        assertEquals("IGNORED", noodleRow.get("status"));
        assertEquals(2, ((Number) noodleRow.get("occurrence_count")).intValue());

        // 手动关联发布页解决「充电桩」缺口；未发布草稿应被 409 拒绝
        String draftId = createArticle(admin, "充电桩草稿", "正文", "设施", "FAQ",
                List.of(Map.of("audience", "OWNER")), true, null);
        mvc.perform(post("/api/v1/knowledge/gaps/" + chargeGapId + "/resolve")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("articleId", draftId))))
                .andExpect(status().isConflict());
        publishArticle(admin, draftId);
        mvc.perform(post("/api/v1/knowledge/gaps/" + chargeGapId + "/resolve")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("articleId", draftId))))
                .andExpect(status().isNoContent());

        // 「充电桩」缺口 RESOLVED 后再次复发：自动重开为 OPEN 并清空 resolved_article_id
        assertTrue(gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "INSUFFICIENT", "电动汽车充电桩怎么申请")));
        Map<String, Object> chargeRow = seed.queryForMap(
                "SELECT status, occurrence_count, resolved_article_id FROM knowledge_gap WHERE id = ?",
                UUID.fromString(chargeGapId));
        assertEquals("OPEN", chargeRow.get("status"));
        assertEquals(2, ((Number) chargeRow.get("occurrence_count")).intValue());
        assertNull(chargeRow.get("resolved_article_id"));

        // 手动恢复 IGNORED 缺口为 OPEN
        mvc.perform(post("/api/v1/knowledge/gaps/" + noodleGapId + "/reopen").with(xsrf(admin)))
                .andExpect(status().isNoContent());
        assertEquals("OPEN", seed.queryForObject(
                "SELECT status FROM knowledge_gap WHERE id = ?", String.class, UUID.fromString(noodleGapId)));
    }

    @Test
    void gapToFaqResolvesOnApprovePublishAndManualSourceGapIdResolvesOnPublish() throws Exception {
        UUID t = UUID.fromString(TENANT);
        UUID c = UUID.fromString(COMMUNITY);
        gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "NO_MATCH", "装修保证金多少钱"));
        gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "NO_MATCH", "装修保证金怎么退"));
        gapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                t, c, "OWNER", "CUSTOMER_SERVICE", UUID.randomUUID(), "NO_MATCH", "电梯卡补办费用"));

        JsonNode page = readJson(mvc.perform(get("/api/v1/knowledge/gaps").with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        String gap1 = findGapId(page.get("items"), "多少钱");
        String gap2 = findGapId(page.get("items"), "怎么退");
        String manualGap = findGapId(page.get("items"), "电梯卡");

        // 1) 外发关闭时 GAP_TO_FAQ 返回 403 EXTERNAL_SEND_DISABLED
        mvc.perform(post("/api/v1/knowledge/curation-jobs")
                        .with(xsrf(admin))
                        .header("Idempotency-Key", "gap-faq-off")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "jobType", "GAP_TO_FAQ",
                                "gapIds", List.of(gap1, gap2),
                                "managerGuidance", "装修保证金 2000 元，完工验收无违规 15 个工作日原路退还。"))))
                .andExpect(status().isForbidden());

        // 2) 开启外发后，缺 managerGuidance 返回 400
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = TRUE "
                + "WHERE tenant_id = ? AND community_id = ?", t, c);
        mvc.perform(post("/api/v1/knowledge/curation-jobs")
                        .with(xsrf(admin))
                        .header("Idempotency-Key", "gap-faq-no-guidance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "jobType", "GAP_TO_FAQ",
                                "gapIds", List.of(gap1)))))
                .andExpect(status().isBadRequest());

        // 3) 正常提交 GAP_TO_FAQ，模拟模型返回 2 页（验证 Worker 硬截断为 1 篇 FAQ 提案）
        JsonNode jobResp = readJson(mvc.perform(post("/api/v1/knowledge/curation-jobs")
                        .with(xsrf(admin))
                        .header("Idempotency-Key", "gap-faq-ok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "jobType", "GAP_TO_FAQ",
                                "gapIds", List.of(gap1, gap2),
                                "managerGuidance", "装修保证金 2000 元，完工验收无违规 15 个工作日原路退还。"))))
                .andExpect(status().isAccepted()).andReturn());
        String jobId = jobResp.get("jobId").asText();

        String runtimePayload = json.writeValueAsString(Map.of(
                "schemaVersion", "knowledge-wiki-draft-v1",
                "modelId", "deepseek-flash",
                "promptVersion", "knowledge-curator-v1",
                "proposals", List.of(
                        Map.of(
                                "action", "CREATE_PAGE",
                                "slug", "renovation-deposit-faq",
                                "title", "装修保证金缴纳与退还 FAQ",
                                "summary", "装修保证金 2000 元，验收合格 15 个工作日退还。",
                                "aliases", List.of("装修押金"),
                                "category", "装修管理",
                                "suggestedAudience", "OWNER",
                                "contentMd", "## 收费标准\n装修保证金 2000 元，完工验收无违规 15 个工作日原路退还。",
                                "links", List.of(),
                                "citations", List.of(Map.of("quote", "装修保证金 2000 元，完工验收无违规 15 个工作日原路退还。"))),
                        Map.of(
                                "action", "CREATE_PAGE",
                                "slug", "extra-ignored-faq",
                                "title", "应被截断的第二页",
                                "summary", "忽略",
                                "aliases", List.of(),
                                "category", "装修管理",
                                "suggestedAudience", "STAFF",
                                "contentMd", "多余页面",
                                "links", List.of(),
                                "citations", List.of()))));
        when(runtime.curateChunk(any())).thenReturn(
                new KnowledgeCurationRuntimeClient.CurateChunkResponse(
                        "deepseek-flash", "knowledge-curator-v1", json.readTree(runtimePayload)));

        assertTrue(worker.processOne(new TenantContext(t, c, adminId)));
        JsonNode finished = readJson(mvc.perform(get("/api/v1/knowledge/curation-jobs/" + jobId).with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("SUCCEEDED", finished.get("status").asText());
        assertEquals(1, finished.get("proposals").size(), "GAP_TO_FAQ 必须限制为 1 篇目标 FAQ");
        String faqArticleId = finished.get("proposals").get(0).get("articleId").asText();

        // 批准发布前：两条关联缺口保持 OPEN，且列表带 pendingProposalArticleIds
        JsonNode gapsBeforeApprove = readJson(mvc.perform(get("/api/v1/knowledge/gaps").with(xsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        JsonNode gap1Item = findGapNode(gapsBeforeApprove.get("items"), gap1);
        assertNotNull(gap1Item);
        assertEquals("OPEN", gap1Item.get("status").asText());
        assertEquals(1, gap1Item.get("pendingProposalArticleIds").size());
        assertEquals(faqArticleId, gap1Item.get("pendingProposalArticleIds").get(0).asText());

        // 批准发布后：两条关联缺口同事务自动置 RESOLVED 并回填 resolved_article_id
        mvc.perform(post("/api/v1/knowledge/articles/" + faqArticleId + "/working-revision/approve")
                        .with(xsrf(admin)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmOwnerExposure\":true}"))
                .andExpect(status().isOk());
        for (String id : List.of(gap1, gap2)) {
            Map<String, Object> row = seed.queryForMap(
                    "SELECT status, resolved_article_id FROM knowledge_gap WHERE id = ?", UUID.fromString(id));
            assertEquals("RESOLVED", row.get("status"));
            assertEquals(UUID.fromString(faqArticleId), row.get("resolved_article_id"));
        }

        // 4) 手工转草稿兜底（带 sourceGapId）：保存草稿期间缺口仍为 OPEN，发布后自动 RESOLVED
        String manualArticleId = createArticle(admin, "电梯卡补办说明", "## 费用\n补办每张 20 元。", "门禁", "FAQ",
                List.of(Map.of("audience", "OWNER")), true, manualGap);
        assertEquals("OPEN", seed.queryForObject(
                "SELECT status FROM knowledge_gap WHERE id = ?", String.class, UUID.fromString(manualGap)));
        publishArticle(admin, manualArticleId);
        Map<String, Object> manualRow = seed.queryForMap(
                "SELECT status, resolved_article_id FROM knowledge_gap WHERE id = ?", UUID.fromString(manualGap));
        assertEquals("RESOLVED", manualRow.get("status"));
        assertEquals(UUID.fromString(manualArticleId), manualRow.get("resolved_article_id"));
    }

    private String createArticle(Auth auth, String title, String content, String category, String pageType,
                                 List<Map<String, Object>> audiences, boolean confirmOwner,
                                 String sourceGapId) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("title", title);
        body.put("content", content);
        body.put("category", category);
        body.put("pageType", pageType);
        body.put("audiences", audiences);
        body.put("confirmOwnerExposure", confirmOwner);
        if (sourceGapId != null) {
            body.put("sourceGapId", sourceGapId);
        }
        JsonNode created = readJson(mvc.perform(post("/api/v1/knowledge/articles")
                        .with(xsrf(auth)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn());
        return created.get("id").asText();
    }

    private void updateArticle(Auth auth, String articleId, String title, String content,
                               String category) throws Exception {
        mvc.perform(put("/api/v1/knowledge/articles/" + articleId)
                        .with(xsrf(auth)).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", title, "content", content, "category", category))))
                .andExpect(status().isOk());
    }

    private void publishArticle(Auth auth, String articleId) throws Exception {
        mvc.perform(post("/api/v1/knowledge/articles/" + articleId + "/publish").with(xsrf(auth)))
                .andExpect(status().isOk());
    }

    private static JsonNode findNode(JsonNode items, String articleId) {
        for (JsonNode item : items) {
            if (articleId.equals(item.get("id").asText())) {
                return item;
            }
        }
        return null;
    }

    private static String findGapId(JsonNode items, String contains) {
        for (JsonNode item : items) {
            if (item.path("sampleQuestionRedacted").asText("").contains(contains)) {
                return item.get("id").asText();
            }
        }
        throw new AssertionError("未找到缺口: " + contains);
    }

    private static JsonNode findGapNode(JsonNode items, String gapId) {
        for (JsonNode item : items) {
            if (gapId.equals(item.get("id").asText())) {
                return item;
            }
        }
        return null;
    }

    private UUID seedAccount(String username, String password, String role) {
        UUID accountId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, "
                        + "password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                accountId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), username, "P2测试",
                passwordEncoder.encode(password));
        seed.update("INSERT INTO role_assignment (id, account_id, tenant_id, role) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), accountId, UUID.fromString(TENANT), role);
        return accountId;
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
