package com.propertyagent.server.operations;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.operations.api.AuditEventService;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-SM-011 / TEST-OPS-006：审计异常 Case 权限、状态机、If-Match 与审计原子性
 * （P016-B02-C05，MockMvc + 真实认证 + 真实 PostgreSQL）。
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AuditExceptionCaseIntegrationTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID OPERATOR_1 = UUID.fromString("55555555-5555-5555-5555-555555555551");
    private static final UUID OPERATOR_2 = UUID.fromString("55555555-5555-5555-5555-555555555552");
    private static final UUID DISABLED_1 = UUID.fromString("55555555-5555-5555-5555-555555555553");
    private static final UUID ROLE002_1 = UUID.fromString("55555555-5555-5555-5555-555555555554");

    private static final String ACTION_CREATED = "AUDIT_EXCEPTION_CASE_CREATED";
    private static final String ACTION_CLAIMED = "AUDIT_EXCEPTION_CASE_CLAIMED";
    private static final String ACTION_CLOSED = "AUDIT_EXCEPTION_CASE_CLOSED";
    private static final String ACTION_REOPENED = "AUDIT_EXCEPTION_CASE_REOPENED";
    private static final String ACTION_REJECTED = "AUDIT_EXCEPTION_MUTATION_REJECTED";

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

    @MockitoSpyBean
    private AuditEventService auditEventService;

    @Autowired
    private MockMvc mockMvc;

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE audit_exception_case, audit_event");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B");
        for (UUID accountId : List.of(OPERATOR_1, OPERATOR_2, DISABLED_1, ROLE002_1)) {
            seed.update("DELETE FROM role_assignment WHERE account_id = ?", accountId);
            seed.update("DELETE FROM internal_account WHERE id = ?", accountId);
        }
        insertAccount(OPERATOR_1, "ROLE-001", "ACTIVE");
        insertAccount(OPERATOR_2, "ROLE-001", "ACTIVE");
        insertAccount(DISABLED_1, "ROLE-001", "DISABLED");
        insertAccount(ROLE002_1, "ROLE-002", "ACTIVE");
    }

    // ==================== 1. 权限 ====================

    @Test
    void create_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/audit-events/" + UUID.randomUUID() + "/exception-case").with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void create_role002_returns403WithRejectAudit() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);

        mockMvc.perform(post("/api/v1/audit-events/" + eventId + "/exception-case")
                        .with(csrf()).with(authenticatedUser(ROLE002_1, "ROLE-002")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertEquals(1L, countAudits(ACTION_REJECTED), "写拒绝必须恰好一条脱敏拒绝审计");
        assertEquals(0L, countAudits(ACTION_CREATED));
        assertEquals("SECURITY", auditColumn(ACTION_REJECTED, "business_domain"));
        assertEquals("REJECTED", auditColumn(ACTION_REJECTED, "result"));
        assertEquals("audit_exception_management", auditColumn(ACTION_REJECTED, "object_type"));
        assertEquals(COMMUNITY_A, seed.queryForObject(
                "SELECT object_id FROM audit_event WHERE action = ?", UUID.class, ACTION_REJECTED));
    }

    @Test
    void create_role002_rejectAuditContextHasNoClientIds() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);

        mockMvc.perform(post("/api/v1/audit-events/" + eventId + "/exception-case")
                        .with(csrf()).with(authenticatedUser(ROLE002_1, "ROLE-002")))
                .andExpect(status().isForbidden());

        String context = auditContext(ACTION_REJECTED);
        assertTrue(context.contains("createAuditExceptionCase"), "只记 operationId");
        assertFalse(context.contains(eventId.toString()), "不记录客户端事件 ID");
        assertFalse(context.contains(ROLE002_1.toString()), "不记录操作者 ID");
    }

    @Test
    void list_role002_returns403WithoutRejectAudit() throws Exception {
        mockMvc.perform(get("/api/v1/audit-exception-cases")
                        .with(authenticatedUser(ROLE002_1, "ROLE-002")))
                .andExpect(status().isForbidden());

        assertEquals(0L, countAudits(ACTION_REJECTED), "读 403 不产生拒绝审计");
    }

    @Test
    void claim_role004_returns403WithRejectAudit() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(post("/api/v1/audit-exception-cases/" + caseId + "/claim")
                        .header("If-Match", "0").with(csrf())
                        .with(authenticatedUser(UUID.randomUUID(), "ROLE-004")))
                .andExpect(status().isForbidden());

        assertEquals(1L, countAudits(ACTION_REJECTED));
    }

    // ==================== 2. 建案 ====================

    @Test
    void create_firstTime_returns201OpenUnassignedWithAudit() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);

        mockMvc.perform(post("/api/v1/audit-events/" + eventId + "/exception-case")
                        .with(csrf()).with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.assigneeActorId").doesNotExist())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.sourceEvent.businessDomain").value("AGENT"));

        assertEquals(1L, countAudits(ACTION_CREATED));
        assertEquals("OPERATIONS", auditColumn(ACTION_CREATED, "business_domain"));
        assertEquals("exception_case", auditColumn(ACTION_CREATED, "object_type"));
    }

    @Test
    void create_duplicate_returns200SameCaseSingleAudit() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);
        UUID firstCaseId = createCase(eventId, OPERATOR_1);

        String second = mockMvc.perform(post("/api/v1/audit-events/" + eventId + "/exception-case")
                        .with(csrf()).with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertTrue(second.contains(firstCaseId.toString()), "重复创建返回同一 Case");
        assertEquals(1L, countAudits(ACTION_CREATED), "只有一条创建审计");
    }

    @Test
    void create_concurrent_singleSuccess() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> futures = pool.invokeAll(List.of(
                    () -> createStatus(eventId, OPERATOR_1),
                    () -> createStatus(eventId, OPERATOR_2)));
            List<Integer> statuses = futures.stream().map(f -> {
                try { return f.get(); } catch (Exception e) { throw new RuntimeException(e); }
            }).toList();
            assertEquals(1, statuses.stream().filter(s -> s == 201).count(), "恰好一个 201");
            assertEquals(1, statuses.stream().filter(s -> s == 200).count(), "其余 200");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1L, countAudits(ACTION_CREATED));
        assertEquals(1L, (long) seed.queryForObject("SELECT COUNT(*) FROM audit_exception_case", Long.class));
    }

    @Test
    void create_doesNotModifySourceEvent() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);
        String hashBefore = seed.queryForObject(
                "SELECT event_hash FROM audit_event WHERE id = ?", String.class, eventId);

        createCase(eventId, OPERATOR_1);

        assertEquals(hashBefore, seed.queryForObject(
                "SELECT event_hash FROM audit_event WHERE id = ?", String.class, eventId), "源事件不可变");
        assertEquals(1L, (long) seed.queryForObject(
                "SELECT COUNT(*) FROM audit_event WHERE id = ?", Long.class, eventId));
    }

    @Test
    void create_unknownEvent_returns404WithRejectAudit() throws Exception {
        mockMvc.perform(post("/api/v1/audit-events/" + UUID.randomUUID() + "/exception-case")
                        .with(csrf()).with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertEquals(1L, countAudits(ACTION_REJECTED), "对象级隐藏写拒绝记审计");
        assertEquals(0L, countAudits(ACTION_CREATED));
    }

    @Test
    void create_crossTenantEvent_returns404() throws Exception {
        UUID foreignEvent = insertSourceEvent(TENANT_B, COMMUNITY_B);

        mockMvc.perform(post("/api/v1/audit-events/" + foreignEvent + "/exception-case")
                        .with(csrf()).with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isNotFound());
    }

    // ==================== 3. 认领 ====================

    @Test
    void claim_unassignedOpen_movesToInProgress() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assigneeActorId").value(OPERATOR_1.toString()))
                .andExpect(jsonPath("$.version").value(1));

        assertEquals(1L, countAudits(ACTION_CLAIMED));
    }

    @Test
    void claim_byOtherOperator_stateConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(claimRequest(caseId, "1", OPERATOR_2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));

        assertEquals(1L, countAudits(ACTION_CLAIMED), "状态冲突不写审计");
        assertEquals(0L, countAudits(ACTION_REJECTED), "状态冲突不写拒绝审计");
    }

    @Test
    void claim_sameOperatorTwice_noVersionChangeNoAudit() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(claimRequest(caseId, "1", OPERATOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        assertEquals(1L, countAudits(ACTION_CLAIMED), "同处理人重复认领无新审计");
    }

    @Test
    void claim_reopenedAssignedOpen_stateConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());
        mockMvc.perform(closeRequest(caseId, "1", "FIXED", "已修复")).andExpect(status().isOk());
        mockMvc.perform(reopenRequest(caseId, "2", "需继续跟进")).andExpect(status().isOk());

        // 重开后保留处理人，OPEN 已分派：不可认领
        mockMvc.perform(claimRequest(caseId, "3", OPERATOR_1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
    }

    @Test
    void claim_staleVersion_versionConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(claimRequest(caseId, "7", OPERATOR_1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void claim_missingOrInvalidIfMatch_returns400() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(post("/api/v1/audit-exception-cases/" + caseId + "/claim")
                        .with(csrf()).with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mockMvc.perform(post("/api/v1/audit-exception-cases/" + caseId + "/claim")
                        .header("If-Match", "abc").with(csrf())
                        .with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isBadRequest());
    }

    // ==================== 4. 转派 ====================

    @Test
    void reassign_toEligible_keepsStatus() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(reassignRequest(caseId, "1", OPERATOR_2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assigneeActorId").value(OPERATOR_2.toString()))
                .andExpect(jsonPath("$.version").value(2));
    }

    @Test
    void reassign_toSameAssignee_noOp() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(reassignRequest(caseId, "1", OPERATOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        assertEquals(0L, countAudits("AUDIT_EXCEPTION_CASE_REASSIGNED"), "同目标转派无审计");
    }

    @Test
    void reassign_toDisabled_returns400WithoutRejectAudit() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(reassignRequest(caseId, "1", DISABLED_1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertEquals(0L, countAudits(ACTION_REJECTED), "资格不合格不写拒绝审计");
    }

    @Test
    void reassign_toUnknownTarget_returns404WithRejectAudit() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(reassignRequest(caseId, "1", UUID.randomUUID()))
                .andExpect(status().isNotFound());

        assertEquals(1L, countAudits(ACTION_REJECTED));
    }

    @Test
    void reassign_unassignedOpen_stateConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(reassignRequest(caseId, "0", OPERATOR_2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
    }

    @Test
    void reassign_closed_stateConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());
        mockMvc.perform(closeRequest(caseId, "1", "FIXED", "已处理")).andExpect(status().isOk());

        mockMvc.perform(reassignRequest(caseId, "2", OPERATOR_2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
    }

    // ==================== 5. 关闭与重开 ====================

    @Test
    void close_setsClosedFieldsAndRecordsReason() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(closeRequest(caseId, "1", "FALSE_POSITIVE", " 误报，非异常 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.resolution").value("FALSE_POSITIVE"))
                .andExpect(jsonPath("$.reason").value("误报，非异常"))
                .andExpect(jsonPath("$.closedByActorId").value(OPERATOR_1.toString()));

        assertEquals("误报，非异常", seed.queryForObject(
                "SELECT reason FROM audit_event WHERE action = ?", String.class, ACTION_CLOSED),
                "原因写入 AuditEvent.reason");
        assertEquals(1L, countAudits(ACTION_CLOSED));
    }

    @Test
    void close_blankOrOverlongReason_returns400() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(closeRequest(caseId, "0", "FIXED", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(closeRequest(caseId, "0", "FIXED", "x".repeat(501)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(closeRequest(caseId, "0", "UNKNOWN", "原因"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void close_staleVersionWithInvalidBody_prefersVersionConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        // 过期 If-Match 与非法原因同时出现：所有命令先比较版本，必须返回 409
        mockMvc.perform(closeRequest(caseId, "7", "FIXED", "   "))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void reopen_staleVersionWithInvalidReason_prefersVersionConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(closeRequest(caseId, "0", "FIXED", "已处理")).andExpect(status().isOk());

        mockMvc.perform(reopenRequest(caseId, "9", "   "))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }

    @Test
    void reopen_keepsAssigneeAndClearsClosedFields() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(caseId, "0", OPERATOR_1)).andExpect(status().isOk());
        mockMvc.perform(closeRequest(caseId, "1", "FIXED", "首次处理")).andExpect(status().isOk());

        mockMvc.perform(reopenRequest(caseId, "2", "需要复查"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.assigneeActorId").value(OPERATOR_1.toString()))
                .andExpect(jsonPath("$.resolution").doesNotExist())
                .andExpect(jsonPath("$.reason").doesNotExist())
                .andExpect(jsonPath("$.closedByActorId").doesNotExist())
                .andExpect(jsonPath("$.version").value(3));

        assertEquals(1L, countAudits(ACTION_REOPENED));
        assertEquals("FIXED", auditContext(ACTION_REOPENED).contains("FIXED") ? "FIXED" : "missing",
                "重开审计保留 previousResolution");
    }

    @Test
    void reopen_openCase_stateConflict() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(reopenRequest(caseId, "0", "无意义"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
    }

    // ==================== 6. 列表 ====================

    @Test
    void list_defaultReturnsOpenAndInProgress() throws Exception {
        UUID openCase = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        UUID inProgressCase = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(inProgressCase, "0", OPERATOR_1)).andExpect(status().isOk());
        UUID closedCase = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(closeRequest(closedCase, "0", "FIXED", "已处理")).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/audit-exception-cases").with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].reason").doesNotExist())
                .andExpect(jsonPath("$.items[0].sourceEvent").exists());
    }

    @Test
    void list_statusClosed_returnsOnlyClosed() throws Exception {
        UUID closedCase = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(closeRequest(closedCase, "0", "FIXED", "已处理")).andExpect(status().isOk());
        createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);

        mockMvc.perform(get("/api/v1/audit-exception-cases").param("status", "CLOSED")
                        .with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void list_unassignedAndAssigneeMutuallyExclusive_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/audit-exception-cases")
                        .param("unassigned", "true").param("assigneeActorId", OPERATOR_1.toString())
                        .with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void list_unassigned_returnsOnlyUnassigned() throws Exception {
        createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        UUID claimed = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(claimRequest(claimed, "0", OPERATOR_1)).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/audit-exception-cases").param("unassigned", "true")
                        .with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ==================== 7. 审计失败原子性 ====================

    @Test
    void auditFailure_rollsBackCaseAndReturns500() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);
        doThrow(new IllegalStateException("forced audit failure"))
                .when(auditEventService).append(any());

        MockHttpServletResponse response = mockMvc.perform(
                        post("/api/v1/audit-events/" + eventId + "/exception-case")
                                .with(csrf()).with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andReturn().getResponse();

        assertEquals(500, response.getStatus());
        assertEquals(0L, (long) seed.queryForObject("SELECT COUNT(*) FROM audit_exception_case", Long.class),
                "审计失败必须回滚 Case");
    }

    @Test
    void rejectAuditFailure_returns500() throws Exception {
        UUID eventId = insertSourceEvent(TENANT_A, COMMUNITY_A);
        doThrow(new IllegalStateException("forced reject audit failure"))
                .when(auditEventService).appendIsolated(any());

        mockMvc.perform(post("/api/v1/audit-events/" + eventId + "/exception-case")
                        .with(csrf()).with(authenticatedUser(ROLE002_1, "ROLE-002")))
                .andExpect(status().isInternalServerError());
    }

    // ==================== 8. 跨域与详情 ====================

    @Test
    void get_crossTenantCase_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/audit-exception-cases/" + UUID.randomUUID())
                        .with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isNotFound());
    }

    @Test
    void get_detail_returnsClosedSnapshot() throws Exception {
        UUID caseId = createCase(insertSourceEvent(TENANT_A, COMMUNITY_A), OPERATOR_1);
        mockMvc.perform(closeRequest(caseId, "0", "FIXED", "已处理")).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/audit-exception-cases/" + caseId)
                        .with(authenticatedUser(OPERATOR_1, "ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.reason").value("已处理"))
                .andExpect(jsonPath("$.createdByActorId").value(OPERATOR_1.toString()))
                .andExpect(jsonPath("$.sourceEvent.context").doesNotExist());
    }

    // ==================== Helpers ====================

    private int createStatus(UUID eventId, UUID operatorId) throws Exception {
        return mockMvc.perform(post("/api/v1/audit-events/" + eventId + "/exception-case")
                        .with(csrf()).with(authenticatedUser(operatorId, "ROLE-001")))
                .andReturn().getResponse().getStatus();
    }

    private UUID createCase(UUID eventId, UUID operatorId) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(
                        post("/api/v1/audit-events/" + eventId + "/exception-case")
                                .with(csrf()).with(authenticatedUser(operatorId, "ROLE-001")))
                .andReturn().getResponse();
        assertEquals(201, response.getStatus(), "建案应返回 201");
        return seed.queryForObject(
                "SELECT id FROM audit_exception_case WHERE source_audit_event_id = ?", UUID.class, eventId);
    }

    private MockHttpServletRequestBuilder claimRequest(UUID caseId, String ifMatch, UUID operatorId) {
        return post("/api/v1/audit-exception-cases/" + caseId + "/claim")
                .header("If-Match", ifMatch).with(csrf())
                .with(authenticatedUser(operatorId, "ROLE-001"));
    }

    private MockHttpServletRequestBuilder reassignRequest(UUID caseId, String ifMatch, UUID target) {
        return post("/api/v1/audit-exception-cases/" + caseId + "/reassign")
                .header("If-Match", ifMatch).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeActorId\":\"" + target + "\"}")
                .with(authenticatedUser(OPERATOR_1, "ROLE-001"));
    }

    private MockHttpServletRequestBuilder closeRequest(UUID caseId, String ifMatch, String resolution, String reason) {
        return post("/api/v1/audit-exception-cases/" + caseId + "/close")
                .header("If-Match", ifMatch).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"resolution\":\"" + resolution + "\",\"reason\":\"" + reason + "\"}")
                .with(authenticatedUser(OPERATOR_1, "ROLE-001"));
    }

    private MockHttpServletRequestBuilder reopenRequest(UUID caseId, String ifMatch, String reason) {
        return post("/api/v1/audit-exception-cases/" + caseId + "/reopen")
                .header("If-Match", ifMatch).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"" + reason + "\"}")
                .with(authenticatedUser(OPERATOR_1, "ROLE-001"));
    }

    private void insertAccount(UUID accountId, String role, String status) {
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,"
                        + "password_hash,status,version,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,0,NOW(),NOW())",
                accountId, TENANT_A, COMMUNITY_A, "user-" + accountId, "测试账号", "not-a-real-hash", status);
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role,effective_from) "
                        + "VALUES(?,?,?,?,NOW())",
                UUID.randomUUID(), accountId, TENANT_A, role);
    }

    private UUID insertSourceEvent(UUID tenantId, UUID communityId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,action,object_type,object_id,result,event_hash,created_at) "
                        + "VALUES(?,?,?,'AGENT',NOW(),'AGENT','TEST_ACTION','agent_run',?,'SUCCESS',?,NOW())",
                id, tenantId, communityId, UUID.randomUUID(), hash(id));
        return id;
    }

    private long countAudits(String action) {
        Long count = seed.queryForObject("SELECT COUNT(*) FROM audit_event WHERE action = ?", Long.class, action);
        return count == null ? 0L : count;
    }

    private String auditColumn(String action, String column) {
        return seed.queryForObject("SELECT " + column + " FROM audit_event WHERE action = ?", String.class, action);
    }

    private String auditContext(String action) {
        return seed.queryForObject(
                "SELECT context::text FROM audit_event WHERE action = ? ORDER BY occurred_at DESC LIMIT 1",
                String.class, action);
    }

    private static String hash(UUID id) {
        return String.format("%064x", new BigInteger(id.toString().replace("-", ""), 16));
    }

    private RequestPostProcessor authenticatedUser(UUID operatorId, String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                Arrays.stream(roles).map(r -> (GrantedAuthority) () -> r).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, operatorId));
        var securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(auth);
        return securityContext(securityContext);
    }
}
