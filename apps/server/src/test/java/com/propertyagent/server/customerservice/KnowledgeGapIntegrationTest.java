package com.propertyagent.server.customerservice;

import com.propertyagent.server.knowledge.application.KnowledgeGapMaintenanceScheduler;
import com.propertyagent.server.knowledge.domain.KnowledgeGapRedactor;
import com.propertyagent.server.knowledge.support.KnowledgeWikiFixtures;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 知识缺口写入集成测试（P018 §5.2.4 / Ticket 02 验收 5）。
 *
 * <p>覆盖服务端确定性脱敏、每 Run 幂等（同 Run 重试不重复累加）、指纹归一化、
 * 200 条 {@code OPEN} 上限（既有指纹继续累加、新指纹不溢出）、90 天归档与
 * 仅客服可上报缺口的边界。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeGapIntegrationTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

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
    private KnowledgeGapMaintenanceScheduler maintenanceScheduler;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private UUID ownerAccountId;
    private UUID conversationId;

    @BeforeEach
    void resetFixtures() {
        seed.update("DELETE FROM knowledge_gap_occurrence");
        seed.update("DELETE FROM knowledge_gap");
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
                VALUES (?, ?, ?, '王五', '13900002222', 0)
                """, contactId, TENANT_ID, COMMUNITY_ID);
        ownerAccountId = UUID.randomUUID();
        seed.update("""
                INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,
                    password_hash, status, version)
                VALUES (?, ?, ?, ?, '13900002222', '$2a$10$placeholder', 'ACTIVE', 0)
                """, ownerAccountId, TENANT_ID, COMMUNITY_ID, contactId);
        conversationId = UUID.randomUUID();
        seed.update("""
                INSERT INTO conversation (id, tenant_id, community_id, owner_account_id, status,
                    control_state, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'OPEN', 'AGENT_ACTIVE', 0, NOW(), NOW())
                """, conversationId, TENANT_ID, COMMUNITY_ID, ownerAccountId);
    }

    @Test
    void gapReason_recordsRedactedSampleOncePerRun() throws Exception {
        UUID messageId = seedOwnerMessage("3栋2单元501的物业费怎么交？手机号13812345678");
        UUID runId = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, messageId);

        JsonNode response = createWorkItem(runId, "gap-once", "NO_MATCH", "客户询问缴费方式");

        assertEquals("WORK_ITEM_CREATED", response.path("outcome").asText());
        assertEquals(1L, gapCount());
        Map<String, Object> gap = seed.queryForMap(
                "SELECT sample_question_redacted, fingerprint, occurrence_count, status"
                        + " FROM knowledge_gap WHERE tenant_id = ?", TENANT_ID);
        String sample = String.valueOf(gap.get("sample_question_redacted"));
        assertFalse(sample.contains("13812345678"), "手机号必须脱敏: " + sample);
        assertFalse(sample.contains("3栋2单元501"), "房号必须脱敏: " + sample);
        assertTrue(sample.contains("[手机号]"), "脱敏占位符应保留语义: " + sample);
        assertEquals(1, ((Number) gap.get("occurrence_count")).intValue());
        assertEquals("OPEN", gap.get("status"));
        assertEquals(1L, occurrenceCount());

        // 同 Run + 同幂等键重放：不再累加
        createWorkItem(runId, "gap-once", "NO_MATCH", "客户询问缴费方式");
        assertEquals(1L, gapCount());
        assertEquals(1L, occurrenceCount());
        assertEquals(1, occurrenceCountValue());

        // 同 Run 换幂等键（重试）：出现记录唯一键兜底，仍只加 1
        createWorkItem(runId, "gap-once-retry", "NO_MATCH", "客户询问缴费方式");
        assertEquals(1L, occurrenceCount());
        assertEquals(1, occurrenceCountValue());
    }

    @Test
    void gapReason_normalizesFingerprintAcrossWhitespaceAndWidth() throws Exception {
        UUID firstMessage = seedOwnerMessage("物业费怎么交");
        UUID secondMessage = seedOwnerMessage("物业费　怎么交？");
        UUID firstRun = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, firstMessage);
        UUID secondRun = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, secondMessage);

        createWorkItem(firstRun, "gap-norm-1", "NO_MATCH", "缴费方式");
        createWorkItem(secondRun, "gap-norm-2", "INSUFFICIENT", "缴费方式");

        assertEquals(1L, gapCount(), "归一化后同一问题只保留一条缺口");
        assertEquals(2L, occurrenceCount());
        assertEquals(2, occurrenceCountValue());
    }

    @Test
    void gapCap_existingFingerprintStillIncrementsNewFingerprintSkipped() throws Exception {
        seedOpenGaps(200);
        String question = "垃圾清运时间是几点";
        String existingFingerprint = KnowledgeGapRedactor.fingerprint(question);
        seed.update("""
                INSERT INTO knowledge_gap (id, tenant_id, community_id, audience, fingerprint,
                    sample_question_redacted, agent_type, occurrence_count, last_seen_at, status,
                    created_at, updated_at)
                VALUES (?, ?, ?, 'OWNER', ?, '已有缺口', 'CUSTOMER_SERVICE', 3, NOW(), 'OPEN', NOW(), NOW())
                """, UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, existingFingerprint);

        UUID messageId = seedOwnerMessage(question);
        UUID runId = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, messageId);
        createWorkItem(runId, "gap-cap-existing", "NO_MATCH", "垃圾清运");

        assertEquals(201L, gapCount(), "既有指纹继续累加，不新增行");
        Long existingCount = seed.queryForObject(
                "SELECT occurrence_count FROM knowledge_gap WHERE fingerprint = ?",
                Long.class, existingFingerprint);
        assertEquals(4L, existingCount, "既有指纹在满额时仍精确加 1");

        UUID newMessage = seedOwnerMessage("访客车辆如何登记");
        UUID newRun = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, newMessage);
        createWorkItem(newRun, "gap-cap-new", "NO_MATCH", "访客车辆");

        assertEquals(201L, gapCount(), "新指纹在满额时不得溢出新增");
        assertEquals(0L, seed.queryForObject(
                "SELECT count(*) FROM knowledge_gap_occurrence WHERE agent_run_id = ?",
                Long.class, newRun));
    }

    @Test
    void staleOpenGaps_areArchivedAfterNinetyDays() {
        UUID stale = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        seed.update("""
                INSERT INTO knowledge_gap (id, tenant_id, community_id, audience, fingerprint,
                    sample_question_redacted, agent_type, occurrence_count, last_seen_at, status,
                    created_at, updated_at)
                VALUES (?, ?, ?, 'OWNER', ?, '旧问题', 'CUSTOMER_SERVICE', 1,
                    now() - interval '91 days', 'OPEN', NOW(), NOW())
                """, stale, TENANT_ID, COMMUNITY_ID, "a".repeat(64));
        seed.update("""
                INSERT INTO knowledge_gap (id, tenant_id, community_id, audience, fingerprint,
                    sample_question_redacted, agent_type, occurrence_count, last_seen_at, status,
                    created_at, updated_at)
                VALUES (?, ?, ?, 'OWNER', ?, '新问题', 'CUSTOMER_SERVICE', 1, NOW(), 'OPEN', NOW(), NOW())
                """, fresh, TENANT_ID, COMMUNITY_ID, "b".repeat(64));

        maintenanceScheduler.archiveStaleGaps();

        Map<String, Object> staleRow = seed.queryForMap(
                "SELECT status, archived_at FROM knowledge_gap WHERE id = ?", stale);
        assertEquals("ARCHIVED", staleRow.get("status"));
        assertNotNull(staleRow.get("archived_at"));
        assertEquals("OPEN", seed.queryForObject(
                "SELECT status FROM knowledge_gap WHERE id = ?", String.class, fresh));
    }

    @Test
    void otherAgentTypesCannotReportGapReason() throws Exception {
        UUID runId = UUID.randomUUID();
        seed.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,
                    status, payload_version, payload, registration_key)
                VALUES (?, ?, ?, ?, 'WORK_ORDER', 'QUEUED', 'agent-run-v1', '{}'::jsonb, ?)
                """, UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, runId, "fixture:" + runId);

        String body = "{\"type\":\"CONVERSATION\",\"objectId\":\"" + conversationId
                + "\",\"summary\":\"转人工\",\"knowledgeGapReason\":\"NO_MATCH\"}";
        var response = postTool("/internal/agent-tools/create-work-item", body, runId,
                "gap-wo-run");

        assertEquals(400, response.getStatus(), response.getContentAsString());
        assertEquals("INVALID_TOOL_ARGUMENT", readJson(response).path("code").asText());
        assertEquals(0L, gapCount());
    }

    @Test
    void createWorkItemWithoutGapReasonDoesNotRecordGap() throws Exception {
        UUID messageId = seedOwnerMessage("物业费怎么交");
        UUID runId = KnowledgeWikiFixtures.seedCustomerServiceRun(seed, TENANT_ID, COMMUNITY_ID,
                conversationId, messageId);

        String body = "{\"type\":\"CONVERSATION\",\"objectId\":\"" + conversationId
                + "\",\"summary\":\"转人工\"}";
        var response = postTool("/internal/agent-tools/create-work-item", body, runId,
                "no-gap-reason");

        assertEquals(200, response.getStatus(), response.getContentAsString());
        assertEquals(0L, gapCount());
        assertEquals(0L, occurrenceCount());
    }

    @Test
    void missingSourceMessageIdDoesNotBlockHandoffOrRecordGap() throws Exception {
        UUID runId = UUID.randomUUID();
        seed.update("""
                INSERT INTO agent_run (id, tenant_id, community_id, agent_run_id, agent_type,
                    status, payload_version, payload, registration_key)
                VALUES (?, ?, ?, ?, 'CUSTOMER_SERVICE', 'QUEUED', 'agent-run-v1', ?::jsonb, ?)
                """, UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, runId,
                "{\"conversationId\":\"" + conversationId + "\"}", "fixture:" + runId);

        String body = "{\"type\":\"CONVERSATION\",\"objectId\":\"" + conversationId
                + "\",\"summary\":\"转人工\",\"knowledgeGapReason\":\"NO_MATCH\"}";
        var response = postTool("/internal/agent-tools/create-work-item", body, runId,
                "gap-missing-message");

        assertEquals(200, response.getStatus(), response.getContentAsString());
        assertEquals("WORK_ITEM_CREATED", readJson(response).path("outcome").asText(),
                "辅助缺口观测不得阻断 L3 建单/转人工");
        assertEquals("WAITING_STAFF", seed.queryForObject(
                "SELECT status FROM conversation WHERE id = ?", String.class, conversationId));
        assertEquals(0L, gapCount());
        assertEquals(0L, occurrenceCount());
    }

    // ---------- 辅助 ----------

    private UUID seedOwnerMessage(String content) {
        UUID messageId = UUID.randomUUID();
        seed.update("""
                INSERT INTO message (id, tenant_id, community_id, conversation_id, sender_type,
                    sender_id, sender_name, channel, content, created_at)
                VALUES (?, ?, ?, ?, 'OWNER', ?, '王五', 'OWNER_WEB', ?, NOW())
                """, messageId, TENANT_ID, COMMUNITY_ID, conversationId, ownerAccountId, content);
        return messageId;
    }

    private JsonNode createWorkItem(UUID runId, String idempotencyKey, String reason, String summary)
            throws Exception {
        String body = "{\"type\":\"CONVERSATION\",\"objectId\":\"" + conversationId
                + "\",\"summary\":\"" + summary + "\",\"knowledgeGapReason\":\"" + reason + "\"}";
        var response = postTool("/internal/agent-tools/create-work-item", body, runId,
                idempotencyKey);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return readJson(response);
    }

    private org.springframework.mock.web.MockHttpServletResponse postTool(String path, String body,
                                                                        UUID runId, String idempotencyKey)
            throws Exception {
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

    private JsonNode readJson(org.springframework.mock.web.MockHttpServletResponse response)
            throws Exception {
        return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private long gapCount() {
        Long count = seed.queryForObject(
                "SELECT count(*) FROM knowledge_gap WHERE tenant_id = ?", Long.class, TENANT_ID);
        assertNotNull(count);
        return count;
    }

    private long occurrenceCount() {
        Long count = seed.queryForObject(
                "SELECT count(*) FROM knowledge_gap_occurrence WHERE tenant_id = ?",
                Long.class, TENANT_ID);
        assertNotNull(count);
        return count;
    }

    private int occurrenceCountValue() {
        Integer count = seed.queryForObject(
                "SELECT occurrence_count FROM knowledge_gap WHERE tenant_id = ? ORDER BY created_at LIMIT 1",
                Integer.class, TENANT_ID);
        assertNotNull(count);
        return count;
    }

    /** 直接写入 N 条 {@code OPEN} 缺口，用于 200 上限分支。 */
    private void seedOpenGaps(int count) {
        List<Object[]> rows = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            rows.add(new Object[]{UUID.randomUUID(), TENANT_ID, COMMUNITY_ID,
                    String.format("%064x", index)});
        }
        seed.batchUpdate("""
                INSERT INTO knowledge_gap (id, tenant_id, community_id, audience, fingerprint,
                    sample_question_redacted, agent_type, occurrence_count, last_seen_at, status,
                    created_at, updated_at)
                VALUES (?, ?, ?, 'OWNER', ?, '历史缺口', 'CUSTOMER_SERVICE', 1, NOW(), 'OPEN', NOW(), NOW())
                """, rows);
    }
}
