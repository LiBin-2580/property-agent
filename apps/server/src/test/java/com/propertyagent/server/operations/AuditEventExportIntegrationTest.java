package com.propertyagent.server.operations;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-OPS-005：审计事件 CSV 导出集成测试（MockMvc + 真实认证 + 真实 PostgreSQL + 真实审计写入）。
 *
 * <p>覆盖权限与角色、可信 Tenant/Community 隔离、时间范围校验、左闭右开与 asOf 截断、
 * 10,000/10,001 上限、CSV 字段与安全、操作审计、响应头与无留存、重复请求。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AuditEventExportIntegrationTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID COMMUNITY_OTHER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID OPERATOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant AS_OF = Instant.parse("2026-10-03T04:00:00Z");
    private static final Duration MAX_RANGE = Duration.ofHours(31L * 24);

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
        registry.add("app.seed.tenant-id", () -> TENANT_A.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_A.toString());
    }

    @MockitoBean
    private MinioClient minioClient;

    @MockitoBean
    private CurrentActorService currentActorService;

    @MockitoBean
    private Clock clock;

    @MockitoSpyBean
    private AuditEventRepository auditEventRepository;

    @MockitoSpyBean
    private AuditEventService auditEventService;

    @Autowired
    private MockMvc mockMvc;

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(AS_OF);
        when(currentActorService.currentInternalActor())
                .thenReturn(java.util.Optional.of(
                        new CurrentActorService.InternalActor(OPERATOR_ID, "测试管理员", List.of("ROLE-001"))));
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE') ON CONFLICT DO NOTHING",
                COMMUNITY_OTHER, TENANT_A, "Other Community");
    }

    // ==================== 1. 权限与角色 ====================

    @Test
    void export_role001_returnsCsv() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        MockHttpServletResponse response = performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001");

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("TEST_ACTION"));
    }

    @Test
    void export_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/audit-events/export")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rangeBody(AS_OF.minusSeconds(3600), AS_OF))
                        .with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void export_role002_returns403() throws Exception {
        assertForbidden("ROLE-002");
    }

    @Test
    void export_role003_returns403() throws Exception {
        assertForbidden("ROLE-003");
    }

    @Test
    void export_role004_returns403() throws Exception {
        assertForbidden("ROLE-004");
    }

    @Test
    void export_multiRoleWithout001_returns403() throws Exception {
        assertForbidden("ROLE-002", "ROLE-003", "ROLE-004");
    }

    @Test
    void export_role001WithOtherRoles_succeeds() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        assertEquals(200, performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF),
                "ROLE-001", "ROLE-002").getStatus());
    }

    @Test
    void export_nonRoleRequest_doesNotWriteExportAudit() throws Exception {
        assertForbidden("ROLE-002");

        assertEquals(0L, countExportAudits(), "非 ROLE-001 拒绝不得按 BR-032 记导出审计");
    }

    // ==================== 2. Tenant / Community 隔离 ====================

    @Test
    void export_excludesOtherTenantEvents() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TENANT_A_EVENT", "SUCCESS");
        insertEventFor(TENANT_B, COMMUNITY_B, AS_OF.minusSeconds(60), "AGENT", "TENANT_B_EVENT", "SUCCESS");

        String csv = csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001"));

        assertTrue(csv.contains("TENANT_A_EVENT"));
        assertFalse(csv.contains("TENANT_B_EVENT"), "其他 Tenant 事件不得导出");
    }

    @Test
    void export_excludesOtherCommunityEvents() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "COMMUNITY_A_EVENT", "SUCCESS");
        insertEventFor(TENANT_A, COMMUNITY_OTHER, AS_OF.minusSeconds(60), "AGENT", "COMMUNITY_OTHER_EVENT", "SUCCESS");

        String csv = csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001"));

        assertTrue(csv.contains("COMMUNITY_A_EVENT"));
        assertFalse(csv.contains("COMMUNITY_OTHER_EVENT"), "同 Tenant 其他 Community 事件不得导出");
    }

    @Test
    void export_forgedTenantHeader_ignored() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "REAL_EVENT", "SUCCESS");

        MockHttpServletResponse response = mockMvc.perform(exportRequest(rangeBody(AS_OF.minusSeconds(3600), AS_OF))
                        .header("X-Tenant-Id", TENANT_B.toString())
                        .header("X-Community-Id", COMMUNITY_B.toString())
                        .with(authenticatedUser("ROLE-001")))
                .andReturn().getResponse();
        String csv = csvOf(response);

        assertTrue(csv.contains("REAL_EVENT"));
        assertFalse(csv.contains("TENANT_B"));
    }

    // ==================== 3. 时间范围校验 ====================

    @Test
    void export_missingFrom_returns400AndRejectedAudit() throws Exception {
        mockMvc.perform(exportRequest("{\"to\":\"" + AS_OF + "\"}").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));

        assertEquals(1L, countExportAudits());
        assertEquals("REJECTED", singleExportAuditResult());
    }

    @Test
    void export_missingTo_returns400() throws Exception {
        mockMvc.perform(exportRequest("{\"from\":\"" + AS_OF.minusSeconds(3600) + "\"}")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_fromNotBeforeTo_returns400() throws Exception {
        Instant from = AS_OF.minusSeconds(60);
        mockMvc.perform(exportRequest(rangeBody(from, from.minusSeconds(60))).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_fromNotBeforeAsOf_returns400() throws Exception {
        mockMvc.perform(exportRequest(rangeBody(AS_OF.plusSeconds(60), AS_OF.plusSeconds(120)))
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_rangeExactly31Days_allowed() throws Exception {
        Instant from = AS_OF.minus(MAX_RANGE);

        assertEquals(200, performExport(rangeBody(from, AS_OF), "ROLE-001").getStatus());
    }

    @Test
    void export_rangeOneMillisecondOver31Days_returns400() throws Exception {
        Instant from = AS_OF.minus(MAX_RANGE).minusMillis(1);

        mockMvc.perform(exportRequest(rangeBody(from, AS_OF)).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_malformedTimestamp_returns400() throws Exception {
        mockMvc.perform(exportRequest("{\"from\":\"not-a-time\",\"to\":\"" + AS_OF + "\"}")
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EXPORT_RANGE"));
    }

    @Test
    void export_invalidObjectIdUuid_returns400ValidationFailedAndRejectedAudit() throws Exception {
        String body = "{\"from\":\"" + AS_OF.minusSeconds(3600) + "\",\"to\":\"" + AS_OF
                + "\",\"objectId\":\"not-a-uuid\"}";

        mockMvc.perform(exportRequest(body).with(authenticatedUser("ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertEquals(1L, countExportAudits(), "进入 Handler 的 UUID 校验失败仍需追加 REJECTED 导出审计");
        assertEquals("REJECTED", singleExportAuditResult());
    }

    // ==================== 4. 左闭右开与 asOf 截断 ====================

    @Test
    void export_fromInclusive_toExclusive() throws Exception {
        Instant from = AS_OF.minusSeconds(7200);
        Instant to = AS_OF.minusSeconds(3600);
        insertEvent(from.minusMillis(1), "AGENT", "BEFORE_FROM", "SUCCESS");
        insertEvent(from, "AGENT", "AT_FROM", "SUCCESS");
        insertEvent(to.minusMillis(1), "AGENT", "INSIDE_TO", "SUCCESS");
        insertEvent(to, "AGENT", "AT_TO", "SUCCESS");

        String csv = csvOf(performExport(rangeBody(from, to), "ROLE-001"));

        assertFalse(csv.contains("BEFORE_FROM"), "早于 from 应排除");
        assertTrue(csv.contains("AT_FROM"), "等于 from 应包含");
        assertTrue(csv.contains("INSIDE_TO"), "早于 to 应包含");
        assertFalse(csv.contains("AT_TO"), "等于 to 应排除");
        assertEquals(2, countDataRows(csv));
    }

    @Test
    void export_toAfterAsOf_truncatedToAsOf() throws Exception {
        Instant from = AS_OF.minusSeconds(7200);
        Instant to = AS_OF.plusSeconds(3600);
        insertEvent(AS_OF.minusSeconds(1), "AGENT", "BEFORE_ASOF", "SUCCESS");
        insertEvent(AS_OF, "AGENT", "AT_ASOF", "SUCCESS");
        insertEvent(AS_OF.plusSeconds(1), "AGENT", "AFTER_ASOF", "SUCCESS");

        String csv = csvOf(performExport(rangeBody(from, to), "ROLE-001"));

        assertTrue(csv.contains("BEFORE_ASOF"));
        assertFalse(csv.contains("AT_ASOF"), "asOf 时刻应排除");
        assertFalse(csv.contains("AFTER_ASOF"), "超过 asOf 的事件应排除");
    }

    @Test
    void export_toEqualsAsOf_excludesAsOfInstant() throws Exception {
        insertEvent(AS_OF, "AGENT", "AT_ASOF", "SUCCESS");

        String csv = csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001"));

        assertFalse(csv.contains("AT_ASOF"));
        assertEquals(0, countDataRows(csv));
    }

    // ==================== 5. 10,000 / 10,001 上限 ====================

    @Test
    void export_exactly10000Rows_succeeds() throws Exception {
        insertEvents(10_000, AS_OF.minusSeconds(600), "AGENT", "BULK_ACTION", "SUCCESS");
        Instant from = AS_OF.minusSeconds(3600);

        MockHttpServletResponse response = performExport(rangeBody(from, AS_OF), "ROLE-001");

        assertEquals(200, response.getStatus());
        assertEquals(10_000, countDataRows(csvOf(response)));
        assertEquals("SUCCESS", singleExportAuditResult());
        assertEquals(10_000, singleExportAuditRowCount());
    }

    @Test
    void export_10001Rows_returns422WithoutPartialCsv() throws Exception {
        insertEvents(10_001, AS_OF.minusSeconds(600), "AGENT", "BULK_ACTION", "SUCCESS");
        Instant from = AS_OF.minusSeconds(3600);

        MockHttpServletResponse response = performExport(rangeBody(from, AS_OF), "ROLE-001");

        assertEquals(422, response.getStatus());
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertFalse(body.contains("\uFEFF"), "超限响应不得包含 CSV BOM");
        assertFalse(body.contains("occurredAt"), "超限响应不得包含 CSV 表头");
        assertEquals("REJECTED", singleExportAuditResult());
        assertEquals(10_001, singleExportAuditRowCount(), "超限审计记录已观察下界 10,001");
    }

    // ==================== 6. CSV 内容、字段白名单与筛选一致 ====================

    @Test
    void export_filtersMatchBusinessFilters() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "AGENT_OK", "SUCCESS");
        insertEvent(AS_OF.minusSeconds(60), "BILLING", "BILLING_OK", "SUCCESS");
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "AGENT_FAILED", "FAILURE");

        String body = "{\"from\":\"" + AS_OF.minusSeconds(3600) + "\",\"to\":\"" + AS_OF
                + "\",\"businessDomain\":\"AGENT\",\"result\":\"SUCCESS\"}";
        String csv = csvOf(performExport(body, "ROLE-001"));

        assertTrue(csv.contains("AGENT_OK"));
        assertFalse(csv.contains("BILLING_OK"), "业务域筛选应生效");
        assertFalse(csv.contains("AGENT_FAILED"), "结果筛选应生效");
    }

    @Test
    void export_csvHeaderMatchesWhitelist() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        List<String> header = parseCsv(csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001"))).get(0);

        assertEquals(List.of("id", "occurredAt", "businessDomain", "actorType", "action", "riskLevel",
                "objectType", "objectId", "fromState", "toState", "result", "correlationId"), header);
    }

    @Test
    void export_excludesNonWhitelistedColumns() throws Exception {
        UUID eventId = insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        String csv = csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001"));

        assertFalse(csv.contains(OPERATOR_ID.toString()), "actorId 不得导出");
        assertFalse(csv.contains("secret_reason"), "reason 不得导出");
        assertTrue(csv.contains(eventId.toString()), "id 属于白名单");
    }

    @Test
    void export_nullColumnsBecomeEmptyCells() throws Exception {
        insertEventWithNulls(AS_OF.minusSeconds(60));

        List<String> row = parseCsv(csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001"))).get(1);

        assertEquals("", row.get(5), "riskLevel");
        assertEquals("", row.get(8), "fromState");
        assertEquals("", row.get(9), "toState");
        assertEquals("", row.get(11), "correlationId");
    }

    @Test
    void export_formulaGuardAppliedInRealCsv() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "=cmd|'/c calc'!A0", "SUCCESS");
        insertEvent(AS_OF.minusSeconds(59), "AGENT", "+1", "SUCCESS");

        List<List<String>> rows = parseCsv(csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001")));

        assertEquals("'=cmd|'/c calc'!A0", rows.get(1).get(4));
        assertEquals("'+1", rows.get(2).get(4));
    }

    @Test
    void export_rowsAreOrderedByOccurredAtAscending() throws Exception {
        insertEvent(AS_OF.minusSeconds(30), "AGENT", "SECOND", "SUCCESS");
        insertEvent(AS_OF.minusSeconds(90), "AGENT", "FIRST", "SUCCESS");
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "THIRD", "SUCCESS");

        List<List<String>> rows = parseCsv(csvOf(performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001")));

        assertEquals("FIRST", rows.get(1).get(4));
        assertEquals("THIRD", rows.get(2).get(4));
        assertEquals("SECOND", rows.get(3).get(4));
    }

    // ==================== 7. 响应头与无留存 ====================

    @Test
    void export_setsAttachmentAndNoStoreHeaders() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        mockMvc.perform(exportRequest(rangeBody(AS_OF.minusSeconds(3600), AS_OF))
                        .with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("audit-events.csv")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
    }

    @Test
    void export_doesNotUseObjectStorage() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001");

        verifyNoInteractions(minioClient);
    }

    // ==================== 8. 操作审计 ====================

    @Test
    void export_success_writesExactlyOneAudit() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");
        insertEvent(AS_OF.minusSeconds(50), "AGENT", "TEST_ACTION_2", "SUCCESS");

        performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001");

        assertEquals(1L, countExportAudits());
        assertEquals("OPERATIONS", exportAuditColumn("business_domain"));
        assertEquals("STAFF", exportAuditColumn("actor_type"));
        assertEquals(OPERATOR_ID, seed.queryForObject(
                "SELECT actor_id FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", UUID.class));
        assertEquals("audit_event_export", exportAuditColumn("object_type"));
        assertEquals("SUCCESS", exportAuditColumn("result"));
        assertNotNull(seed.queryForObject(
                "SELECT object_id FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", UUID.class),
                "objectId 应为本次审计事件自身 UUID");
        assertNotNull(seed.queryForObject(
                "SELECT correlation_id FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", String.class),
                "correlationId 应为服务端生成 UUID");
    }

    @Test
    void export_auditSummaryExcludesFilterValuesAndContent() throws Exception {
        UUID filterObjectId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "SECRET_ACTION_VALUE", "SUCCESS");

        String body = "{\"from\":\"" + AS_OF.minusSeconds(3600) + "\",\"to\":\"" + AS_OF
                + "\",\"objectId\":\"" + filterObjectId + "\"}";
        performExport(body, "ROLE-001");

        String context = seed.queryForObject(
                "SELECT context::text FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", String.class);
        List<String> keys = seed.queryForList(
                "SELECT jsonb_object_keys(context) FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'",
                String.class);

        assertEquals(java.util.Set.of("from", "to", "filterFields", "result", "rowCount"),
                new java.util.HashSet<>(keys), "context 只允许 from/to/filterFields/result/rowCount");
        assertTrue(context.contains("objectId"), "应记录被使用的筛选字段名");
        assertFalse(context.contains(filterObjectId.toString()), "不得记录筛选 UUID 值");
        assertFalse(context.contains("SECRET_ACTION_VALUE"), "不得记录导出内容");
    }

    @Test
    void export_repeatRequest_reauditsEachAttempt() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");

        assertEquals(200, performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001").getStatus());
        assertEquals(200, performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001").getStatus());

        assertEquals(2L, countExportAudits(), "每次请求应重新鉴权、查询、生成并审计");
    }

    @Test
    void export_queryFailure_writesFailureAuditAndReturns500WithoutCsv() throws Exception {
        doThrow(new IllegalStateException("forced query failure"))
                .when(auditEventRepository).selectExportRows(any(), any(), any(), any(), any(), any(),
                        any(), any(), any(), any(), any(), any(), any());

        MockHttpServletResponse response = performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001");

        assertEquals(500, response.getStatus());
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("occurredAt"),
                "查询失败不得返回部分 CSV");
        assertEquals(1L, countExportAudits());
        assertEquals("FAILURE", singleExportAuditResult());
    }

    @Test
    void export_auditWriteFailure_returns500WithoutCsv() throws Exception {
        insertEvent(AS_OF.minusSeconds(60), "AGENT", "TEST_ACTION", "SUCCESS");
        doThrow(new IllegalStateException("forced audit failure"))
                .when(auditEventService).appendIsolated(any());

        MockHttpServletResponse response = performExport(rangeBody(AS_OF.minusSeconds(3600), AS_OF), "ROLE-001");

        assertEquals(500, response.getStatus());
        assertFalse(response.getContentAsString(StandardCharsets.UTF_8).contains("occurredAt"),
                "审计写失败必须先于响应体提交并返回零 CSV 字节");
    }

    // ==================== Helpers ====================

    private void assertForbidden(String... roles) throws Exception {
        mockMvc.perform(exportRequest(rangeBody(AS_OF.minusSeconds(3600), AS_OF))
                        .with(authenticatedUser(roles)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private MockHttpServletRequestBuilder exportRequest(String body) {
        return post("/api/v1/audit-events/export")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(csrf());
    }

    private MockHttpServletResponse performExport(String body, String... roles) throws Exception {
        MockHttpServletRequestBuilder request = exportRequest(body);
        if (roles.length > 0) {
            request = request.with(authenticatedUser(roles));
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        return result.getResponse();
    }

    private static String rangeBody(Instant from, Instant to) {
        return "{\"from\":\"" + from + "\",\"to\":\"" + to + "\"}";
    }

    private String csvOf(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, response.getStatus(),
                "期望 CSV 响应，实际状态 " + response.getStatus() + " 体：" + body);
        return body;
    }

    private long countExportAudits() {
        Long count = seed.queryForObject(
                "SELECT COUNT(*) FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", Long.class);
        return count == null ? 0L : count;
    }

    private String singleExportAuditResult() {
        return seed.queryForObject(
                "SELECT result FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", String.class);
    }

    private Integer singleExportAuditRowCount() {
        return seed.queryForObject(
                "SELECT (context ->> 'rowCount')::int FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'",
                Integer.class);
    }

    /** 仅接受测试内固定列名常量，避免拼接用户输入。 */
    private String exportAuditColumn(String column) {
        return seed.queryForObject(
                "SELECT " + column + " FROM audit_event WHERE action = 'AUDIT_EVENTS_EXPORTED'", String.class);
    }

    private UUID insertEvent(Instant occurredAt, String domain, String action, String result) {
        return insertEventFor(TENANT_A, COMMUNITY_A, occurredAt, domain, action, result);
    }

    private UUID insertEventFor(UUID tenantId, UUID communityId, Instant occurredAt,
                                String domain, String action, String result) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,actor_id,actor_name,action,risk_level,object_type,object_id,"
                        + "from_state,to_state,result,reason,correlation_id,event_hash,created_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NOW())",
                id, tenantId, communityId, domain, Timestamp.from(occurredAt),
                "STAFF", OPERATOR_ID, "测试操作人", action, "L1", "test_object", UUID.randomUUID(),
                null, null, result, "secret_reason", "corr-" + id, hash(id));
        return id;
    }

    /** object_id/action/result 为 NOT NULL 列，可空列用 null 验证空单元格。 */
    private void insertEventWithNulls(Instant occurredAt) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,actor_id,action,object_type,object_id,result,event_hash,created_at)"
                        + " VALUES(?,?,?,'AGENT',?,?,?,?,?,?,?,?,NOW())",
                id, TENANT_A, COMMUNITY_A, Timestamp.from(occurredAt),
                "STAFF", OPERATOR_ID, "NULL_FIELDS_ACTION", "test_object", UUID.randomUUID(), "SUCCESS", hash(id));
    }

    private void insertEvents(int count, Instant occurredAt, String domain, String action, String result) {
        List<Object[]> batch = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            batch.add(new Object[]{id, TENANT_A, COMMUNITY_A, domain, Timestamp.from(occurredAt),
                    "STAFF", OPERATOR_ID, "批量操作人", action, "L1", "test_object", UUID.randomUUID(),
                    null, null, result, null, "bulk-" + i, hash(id)});
        }
        seed.batchUpdate("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                + "actor_type,actor_id,actor_name,action,risk_level,object_type,object_id,"
                + "from_state,to_state,result,reason,correlation_id,event_hash,created_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NOW())", batch);
    }

    private static String hash(UUID id) {
        return String.format("%064x", new BigInteger(id.toString().replace("-", ""), 16));
    }

    private RequestPostProcessor authenticatedUser(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                Arrays.stream(roles).map(r -> (GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_ID));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }

    /** 解析 CSV 响应体（BOM 已去除），返回全部行。 */
    private static List<List<String>> parseCsv(String raw) {
        String text = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        return rows;
    }

    private static int countDataRows(String csv) {
        return Math.max(0, parseCsv(csv).size() - 1);
    }
}
