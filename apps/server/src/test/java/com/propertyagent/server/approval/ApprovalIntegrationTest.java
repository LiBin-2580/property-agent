package com.propertyagent.server.approval;

import com.propertyagent.server.approval.application.ApprovalRequestApplicationService;
import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.workflow.application.ApprovalExpireTaskHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.propertyagent.server.shared.BusinessException;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ApprovalIntegrationTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String EXPECTED_SCOPE = "X-Expected-Approval-Scope";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("app.seed.tenant-id", () -> TENANT.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY.toString());
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.object-storage.endpoint", () -> "http://127.0.0.1:9000");
        registry.add("app.object-storage.access-key", () -> "test");
        registry.add("app.object-storage.secret-key", () -> "test-secret");
        registry.add("app.object-storage.bucket", () -> "property-agent-files");
    }

    @Autowired ApprovalRequestApplicationService approvals;
    @Autowired WorkOrderApprovalCoordinationPort coordinator;
    @Autowired ApprovalExpireTaskHandler expireHandler;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mockMvc;
    private JdbcTemplate fixtureJdbc;

    @org.junit.jupiter.api.BeforeAll
    static void initFixture() { }

    @BeforeEach
    void context() {
        var authentication = new UsernamePasswordAuthenticationToken("approval-test", null,
                List.of(new SimpleGrantedAuthority("ROLE-001")));
        authentication.setDetails(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(authentication);
        fixtureJdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void createsImmutableSnapshotAndDelayedExpiryTask() {
        UUID target = UUID.randomUUID();
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, target, 7,
                "WO-20260828-000001 | 1-101 | 漏水 | PENDING_ASSIGNMENT",
                UUID.randomUUID(), "经理", "紧急派单",
                new WorkOrderAssignmentPayload(null, null, "候选待选择"), null);
        assertNotNull(id);
        assertEquals("PENDING", approvals.get(id).status());
        assertEquals(1, fixtureJdbc.queryForObject("SELECT count(*) FROM workflow_task WHERE business_key=? AND type='approval_expire' AND available_at>now()", Integer.class, "approval-expire:" + id));
        assertEquals(7, Long.parseLong(approvals.get(id).targetVersion()));
    }

    @Test
    void returnedRequestCanCreateOnlyMatchingPreviousRequest() {
        UUID requester = ((TenantContext) org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getDetails()).operatorId();
        UUID target = UUID.randomUUID();
        UUID first = coordinator.createAssignmentApproval(TENANT, COMMUNITY, target, 1, "snapshot", requester, "经理", "首次", new WorkOrderAssignmentPayload(null, null, "首次"), null);
        ApprovalDtos.ApprovalRequestResponse returned = approvals.returnRequest(first, "0", new ApprovalDtos.ApprovalDecisionRequest("补充材料", null));
        assertEquals("RETURNED", returned.status());
        UUID second = coordinator.createAssignmentApproval(TENANT, COMMUNITY, target, 1, "snapshot", requester, "经理", "补充后重提", new WorkOrderAssignmentPayload(null, null, "补充后"), first);
        assertEquals(first, approvals.get(second).previousRequestId());
    }

    @Test
    void delayedHandlerExpiresOnlyPendingApprovalAndIsIdempotent() {
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1, "snapshot", UUID.randomUUID(), "经理", "过期", new WorkOrderAssignmentPayload(null, null, "过期"), null);
        fixtureJdbc.update("UPDATE approval_request SET created_at=now()-interval '2 minutes', expires_at=now()-interval '1 minute' WHERE id=?", id);
        expireHandler.handle("{\"approvalRequestId\":\"" + id + "\"}");
        expireHandler.handle("{\"approvalRequestId\":\"" + id + "\"}");
        assertEquals("EXPIRED", approvals.get(id).status());
        assertEquals(1, fixtureJdbc.queryForObject("SELECT count(*) FROM approval_request WHERE id=? AND status='EXPIRED'", Integer.class, id));
    }

    @Test void pendingScopeForcesPendingStatus() {
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1, "pending", UUID.randomUUID(), "经理", "scope", new WorkOrderAssignmentPayload(null, null, "scope"), null);
        assertEquals("PENDING", approvals.get(id).status());
        assertEquals(1, approvals.list("PENDING", "pending", 0, 20).items().stream().filter(x -> x.id().equals(id)).count());
    }

    @Test void approvalCanBeRejectedAndCannotBeExecutedAgain() {
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1, "reject", UUID.randomUUID(), "经理", "reject", new WorkOrderAssignmentPayload(null, null, "reject"), null);
        assertEquals("REJECTED", approvals.reject(id, "0", new ApprovalDtos.ApprovalDecisionRequest("不通过", null)).status());
        assertThrows(BusinessException.class, () -> approvals.returnRequest(id, "1", new ApprovalDtos.ApprovalDecisionRequest("再次退回", null)));
    }

    @Test void approvalCanBeWithdrawnByRequester() {
        UUID requester = ((TenantContext) org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getDetails()).operatorId();
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1, "withdraw", requester, "经理", "withdraw", new WorkOrderAssignmentPayload(null, null, "withdraw"), null);
        assertEquals("WITHDRAWN", approvals.withdraw(id, "0").status());
    }

    @Test
    void approvalCommandsRejectMismatchedSessionBeforeUpdatingStateOrRecordingIdempotency() throws Exception {
        UUID operator = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        var actor = queryActor(operator, "ROLE-001");
        var mismatchedScopes = List.of(
                UUID.randomUUID() + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001",
                operator + "/" + TENANT + "/" + UUID.randomUUID() + "/ROLE-001",
                operator + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001,ROLE-003");

        for (String action : List.of("approve", "reject", "return", "withdraw")) {
            UUID requester = "withdraw".equals(action) ? operator : UUID.randomUUID();
            UUID id = seedQueryApproval(TENANT, COMMUNITY, requester, false, "L2", Instant.now());
            for (String scope : mismatchedScopes) {
                mockMvc.perform(approvalCommand(action, id).with(authentication(actor))
                                .header(EXPECTED_SCOPE, scope).header("Idempotency-Key", key))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("APPROVAL_SESSION_CHANGED"))
                        .andExpect(jsonPath("$.id").doesNotExist());
            }
            assertEquals("PENDING", fixtureJdbc.queryForObject(
                    "SELECT status FROM approval_request WHERE id=?", String.class, id));
            assertEquals(0L, fixtureJdbc.queryForObject(
                    "SELECT version FROM approval_request WHERE id=?", Long.class, id));
        }
        assertEquals(0, fixtureJdbc.queryForObject(
                "SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?", Integer.class, TENANT, key));
    }

    @Test
    void approvalReadsRequireMatchingSessionWhenSuppliedAndKeepDomainIsolation() throws Exception {
        UUID operator = UUID.randomUUID();
        var actor = queryActor(operator, "ROLE-001");
        UUID visible = seedQueryApproval(TENANT, COMMUNITY, operator, false, "L2", Instant.now());
        UUID finance = seedQueryApproval(TENANT, COMMUNITY, UUID.randomUUID(), true, "L2", Instant.now());
        String listPath = "/api/v1/approval-requests";
        String detailPath = listPath + "/" + visible;
        String activityPath = detailPath + "/activity";
        String matching = operator + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001";
        var mismatchedScopes = List.of(
                UUID.randomUUID() + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001",
                operator + "/" + TENANT + "/" + UUID.randomUUID() + "/ROLE-001",
                operator + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001,ROLE-003");

        for (String path : List.of(listPath, detailPath, activityPath)) {
            for (String scope : mismatchedScopes) {
                mockMvc.perform(get(path).with(authentication(actor)).header(EXPECTED_SCOPE, scope))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("APPROVAL_SESSION_CHANGED"))
                        .andExpect(jsonPath("$.id").doesNotExist())
                        .andExpect(jsonPath("$.items").doesNotExist());
            }
        }

        for (boolean supplyScope : List.of(true, false)) {
            var list = get(listPath).with(authentication(actor)).param("limit", "100");
            var detail = get(detailPath).with(authentication(actor));
            var activity = get(activityPath).with(authentication(actor));
            if (supplyScope) {
                list.header(EXPECTED_SCOPE, matching);
                detail.header(EXPECTED_SCOPE, matching);
                activity.header(EXPECTED_SCOPE, matching);
            }
            mockMvc.perform(list).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].id", hasItem(visible.toString())))
                    .andExpect(jsonPath("$.items[*].id", not(hasItem(finance.toString()))));
            mockMvc.perform(detail).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(visible.toString()));
            mockMvc.perform(activity).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].type").value("CREATED"));
        }

        String financePath = listPath + "/" + finance;
        for (String path : List.of(financePath, financePath + "/activity")) {
            mockMvc.perform(get(path).with(authentication(actor)).header(EXPECTED_SCOPE, matching))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void rejectReturnAndWithdrawKeepAcceptingMatchingAndHeaderlessRequests() throws Exception {
        UUID operator = UUID.randomUUID();
        var actor = queryActor(operator, "ROLE-001");
        var terminalStates = Map.of("reject", "REJECTED", "return", "RETURNED", "withdraw", "WITHDRAWN");
        for (var command : terminalStates.entrySet()) {
            UUID requester = "withdraw".equals(command.getKey()) ? operator : UUID.randomUUID();
            for (boolean supplyScope : List.of(true, false)) {
                UUID id = seedQueryApproval(TENANT, COMMUNITY, requester, false, "L2", Instant.now());
                var request = approvalCommand(command.getKey(), id).with(authentication(actor));
                if (supplyScope) request.header(EXPECTED_SCOPE, operator + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001");
                mockMvc.perform(request)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value(command.getValue()))
                        .andExpect(jsonPath("$.version").value("1"));
            }
        }
    }

    private static MockHttpServletRequestBuilder approvalCommand(String action, UUID id) {
        var request = post("/api/v1/approval-requests/{id}/{action}", id, action)
                .with(csrf()).header("If-Match", "0");
        if (!"withdraw".equals(action)) {
            request.contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"测试审批意见\"}");
        }
        return request;
    }

    @Test void returnedApprovalCanCreateLinkedRequest() {
        UUID requester = ((TenantContext) org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getDetails()).operatorId();
        UUID target = UUID.randomUUID();
        UUID first = coordinator.createAssignmentApproval(TENANT, COMMUNITY, target, 1, "returned", requester, "经理", "returned", new WorkOrderAssignmentPayload(null, null, "returned"), null);
        approvals.returnRequest(first, "0", new ApprovalDtos.ApprovalDecisionRequest("补充", null));
        UUID second = coordinator.createAssignmentApproval(TENANT, COMMUNITY, target, 1, "returned", requester, "经理", "resubmit", new WorkOrderAssignmentPayload(null, null, "resubmit"), first);
        assertEquals(first, approvals.get(second).previousRequestId());
    }

    @Test void expiredApprovalDecisionIsRejected() {
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1, "expired", UUID.randomUUID(), "经理", "expired", new WorkOrderAssignmentPayload(null, null, "expired"), null);
        fixtureJdbc.update("UPDATE approval_request SET created_at=now()-interval '2 minutes', expires_at=now()-interval '1 minute' WHERE id=?", id);
        assertThrows(BusinessException.class, () -> approvals.reject(id, "0", new ApprovalDtos.ApprovalDecisionRequest("过期", null)));
        assertEquals("EXPIRED", approvals.get(id).status());
    }

    @Test void mineScopeIncludesRequestsAwaitingMyApproval() {
        UUID id = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1, "mine", UUID.randomUUID(), "其他发起人", "mine", new WorkOrderAssignmentPayload(null, null, "mine"), null);
        assertEquals(1, approvals.list(null, "mine", 0, 50).items().stream().filter(x -> x.id().equals(id)).count());
    }

    private UUID makeFinanceApproval(UUID id) {
        fixtureJdbc.update("UPDATE approval_request SET requires_role003=true, action_type='COLLECTION_RESUME' WHERE id=?", id);
        return id;
    }

    @Test void role001Plus002SeesNonFinancePlusOwnFinanceApprovals() {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID nonFinance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "non-finance", other, "他人", "non-finance", new WorkOrderAssignmentPayload(null, null, "nf"), null);
        UUID ownApproval = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "own", me, "我", "own", new WorkOrderAssignmentPayload(null, null, "own"), null);
        UUID otherFinance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "other-finance", other, "他人", "other-finance", new WorkOrderAssignmentPayload(null, null, "of"), null);
        makeFinanceApproval(otherFinance);
        var auth = new UsernamePasswordAuthenticationToken("multi-role-001-002", null,
                List.of(new SimpleGrantedAuthority("ROLE-001"), new SimpleGrantedAuthority("ROLE-002")));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, me));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        Set<UUID> visible = approvals.list(null, null, 0, 50).items().stream()
                .map(ApprovalDtos.ApprovalRequestResponse::id).collect(Collectors.toSet());
        var pendingPage = approvals.list(null, "pending", 0, 50);
        assertEquals(pendingPage.total(), approvals.countVisiblePending(),
                "Dashboard 计数应复用 ROLE-001/002 队列范围");
        assertEquals(true, visible.contains(nonFinance), "ROLE-001 应可见非财务审批");
        assertEquals(true, visible.contains(ownApproval), "ROLE-002 应可见本人发起的审批");
        assertEquals(false, visible.contains(otherFinance), "ROLE-001 不应可见他人发起的财务审批");
    }

    @Test void role002Plus003SeesOwnPlusAllFinanceApprovals() {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID ownNonFinance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "own-nf", me, "我", "own-nf", new WorkOrderAssignmentPayload(null, null, "onf"), null);
        UUID otherNonFinance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "other-nf", other, "他人", "other-nf", new WorkOrderAssignmentPayload(null, null, "onf2"), null);
        UUID otherFinance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "other-finance", other, "他人", "other-finance", new WorkOrderAssignmentPayload(null, null, "of2"), null);
        makeFinanceApproval(otherFinance);
        var auth = new UsernamePasswordAuthenticationToken("multi-role-002-003", null,
                List.of(new SimpleGrantedAuthority("ROLE-002"), new SimpleGrantedAuthority("ROLE-003")));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, me));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        Set<UUID> visible = approvals.list(null, null, 0, 50).items().stream()
                .map(ApprovalDtos.ApprovalRequestResponse::id).collect(Collectors.toSet());
        var pendingPage = approvals.list(null, "pending", 0, 50);
        assertEquals(pendingPage.total(), approvals.countVisiblePending(),
                "Dashboard 计数应复用 ROLE-002/003 队列并集");
        assertEquals(true, visible.contains(ownNonFinance), "ROLE-002 应可见本人发起的审批");
        assertEquals(false, visible.contains(otherNonFinance), "ROLE-003 不应可见他人发起的非财务审批");
        assertEquals(true, visible.contains(otherFinance), "ROLE-003 应可见财务审批");
    }

    @Test void role001Plus003SeesAllApprovals() {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID nonFinance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "all-nf", other, "他人", "all-nf", new WorkOrderAssignmentPayload(null, null, "anf"), null);
        UUID finance = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "all-f", other, "他人", "all-f", new WorkOrderAssignmentPayload(null, null, "af"), null);
        makeFinanceApproval(finance);
        var auth = new UsernamePasswordAuthenticationToken("multi-role-001-003", null,
                List.of(new SimpleGrantedAuthority("ROLE-001"), new SimpleGrantedAuthority("ROLE-003")));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, me));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        Set<UUID> visible = approvals.list(null, null, 0, 50).items().stream()
                .map(ApprovalDtos.ApprovalRequestResponse::id).collect(Collectors.toSet());
        var pendingPage = approvals.list(null, "pending", 0, 50);
        assertEquals(pendingPage.total(), approvals.countVisiblePending(),
                "ROLE-001/003 应仅按队列可见范围并集计数");
        assertEquals(true, visible.contains(nonFinance), "ROLE-001 应可见非财务审批");
        assertEquals(true, visible.contains(finance), "ROLE-003 应可见财务审批");
    }

    @Test void role004HasNoVisiblePendingApprovalCount() {
        var auth = new UsernamePasswordAuthenticationToken("role-004", null,
                List.of(new SimpleGrantedAuthority("ROLE-004")));
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, UUID.randomUUID()));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        assertEquals(0, approvals.list(null, "pending", 0, 50).total());
        assertEquals(0, approvals.list(null, "mine", 0, 50).total());
        assertEquals(0, approvals.countVisiblePending());
    }

    @Test
    void dateAndRiskFiltersCountOnlyTheFullVisibleMatchBeforePaging() throws Exception {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Instant start = Instant.parse("2026-09-14T16:00:00Z");
        Instant end = Instant.parse("2026-09-15T16:00:00Z");
        UUID foreignCommunity = UUID.randomUUID();
        UUID foreignTenant = UUID.randomUUID();
        UUID foreignTenantCommunity = UUID.randomUUID();
        fixtureJdbc.update("INSERT INTO tenant (id, name) VALUES (?, '另一个租户')", foreignTenant);
        fixtureJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, '另一个小区', 'INACTIVE')",
                foreignCommunity, TENANT);
        fixtureJdbc.update("INSERT INTO community (id, tenant_id, name) VALUES (?, ?, '外部租户小区')",
                foreignTenantCommunity, foreignTenant);
        seedQueryApproval(TENANT, COMMUNITY, other, false, "L1", start);
        UUID last = seedQueryApproval(TENANT, COMMUNITY, other, false, "L2", end.minusMillis(1));
        UUID ownFinance = seedQueryApproval(TENANT, COMMUNITY, me, true, "L3", start.plusSeconds(5));
        seedQueryApproval(TENANT, COMMUNITY, other, true, "L3", start.plusSeconds(6));
        seedQueryApproval(TENANT, COMMUNITY, other, false, "L1", start.minusMillis(1));
        seedQueryApproval(TENANT, COMMUNITY, other, false, "L2", end);
        seedQueryApproval(TENANT, foreignCommunity, other, false, "L1", start.plusSeconds(5));
        seedQueryApproval(foreignTenant, foreignTenantCommunity, other, false, "L1", start.plusSeconds(5));
        var auth = queryActor(me, "ROLE-001", "ROLE-002");

        mockMvc.perform(get("/api/v1/approval-requests").with(authentication(auth))
                        .param("scope", "pending").param("status", "REJECTED")
                        .param("createdFrom", "2026-09-15").param("createdTo", "2026-09-15").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(last.toString()))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.riskCounts.L1").value(1))
                .andExpect(jsonPath("$.riskCounts.L2").value(1))
                .andExpect(jsonPath("$.riskCounts.L3").value(1));
        mockMvc.perform(get("/api/v1/approval-requests").with(authentication(auth))
                        .param("scope", "mine").param("createdFrom", "2026-09-15")
                        .param("createdTo", "2026-09-15").param("riskLevel", "L3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ownFinance.toString()))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.riskCounts.L1").value(0))
                .andExpect(jsonPath("$.riskCounts.L2").value(0))
                .andExpect(jsonPath("$.riskCounts.L3").value(1));
        mockMvc.perform(get("/api/v1/approval-requests").with(authentication(auth))
                        .param("createdFrom", "2026-09-15").param("createdTo", "2026-09-15").param("offset", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.riskCounts.L3").value(1));
    }

    @Test
    void invalidApprovalListFiltersReturnBadRequest() throws Exception {
        var auth = queryActor(UUID.randomUUID(), "ROLE-001");
        mockMvc.perform(get("/api/v1/approval-requests").with(authentication(auth))
                        .param("createdFrom", "2026-09-16").param("createdTo", "2026-09-15"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(get("/api/v1/approval-requests").with(authentication(auth)).param("riskLevel", "L4"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(get("/api/v1/approval-requests").with(authentication(auth)).param("createdTo", "not-a-date"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void activityProjectsCreationAndPersistedTerminalFactsWithoutContextText() throws Exception {
        UUID requester = UUID.randomUUID();
        UUID human = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "snapshot", requester, "发起人", "内部原因", new WorkOrderAssignmentPayload(null, null, "payload"), null);
        UUID system = coordinator.createAssignmentApproval(TENANT, COMMUNITY, UUID.randomUUID(), 1,
                "snapshot", requester, "发起人", "内部原因", new WorkOrderAssignmentPayload(null, null, "payload"), null);
        var auth = queryActor(requester, "ROLE-001");
        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", human).with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("CREATED"))
                .andExpect(jsonPath("$.items[0].actorName").value("发起人"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        var rejected = approvals.reject(human, "0", new ApprovalDtos.ApprovalDecisionRequest("保密批注", null));
        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", human).with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].occurredAt").value(rejected.createdAt().toString()))
                .andExpect(jsonPath("$.items[1].type").value("REJECTED"))
                .andExpect(jsonPath("$.items[1].occurredAt").value(rejected.decidedAt().toString()))
                .andExpect(jsonPath("$.items[1].actorName").value(rejected.decidedByName()))
                .andExpect(jsonPath("$.items[1].comment").doesNotExist())
                .andExpect(jsonPath("$.items[0].reason").doesNotExist());

        fixtureJdbc.update("UPDATE approval_request SET created_at=now()-interval '2 minutes', "
                + "expires_at=now()-interval '1 minute' WHERE id=?", system);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        expireHandler.handle("{\"approvalRequestId\":\"" + system + "\"}");
        Instant updatedAt = fixtureJdbc.queryForObject("SELECT updated_at FROM approval_request WHERE id=?",
                Timestamp.class, system).toInstant();
        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", system).with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].type").value("EXPIRED"))
                .andExpect(jsonPath("$.items[1].occurredAt").value(updatedAt.toString()))
                .andExpect(jsonPath("$.items[1].actorName").hasJsonPath())
                .andExpect(jsonPath("$.items[1].actorName").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void activityUsesDetailVisibilityForFinancialAndCrossCommunityRequests() throws Exception {
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID foreignCommunity = UUID.randomUUID();
        fixtureJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, '隔离小区', 'INACTIVE')",
                foreignCommunity, TENANT);
        Instant createdAt = Instant.parse("2026-09-15T03:00:00Z");
        UUID otherFinance = seedQueryApproval(TENANT, COMMUNITY, other, true, "L2", createdAt);
        UUID ownFinance = seedQueryApproval(TENANT, COMMUNITY, me, true, "L2", createdAt);
        UUID foreignOwn = seedQueryApproval(TENANT, foreignCommunity, me, false, "L2", createdAt);

        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", otherFinance)
                        .with(authentication(queryActor(me, "ROLE-001", "ROLE-002"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", foreignOwn)
                        .with(authentication(queryActor(me, "ROLE-001", "ROLE-002", "ROLE-003"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", ownFinance)
                        .with(authentication(queryActor(me, "ROLE-002"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].type").value("CREATED"));
        mockMvc.perform(get("/api/v1/approval-requests/{id}/activity", otherFinance)
                        .with(authentication(queryActor(me, "ROLE-003"))))
                .andExpect(status().isOk());
    }

    private UsernamePasswordAuthenticationToken queryActor(UUID operatorId, String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("approval-query-test", null,
                java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList());
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, operatorId));
        return auth;
    }

    private UUID seedQueryApproval(UUID tenantId, UUID communityId, UUID requesterId, boolean finance,
            String riskLevel, Instant createdAt) {
        UUID id = UUID.randomUUID();
        fixtureJdbc.update("""
                INSERT INTO approval_request (
                    id, tenant_id, community_id, action_type, target_type, target_id, target_summary,
                    target_version, risk_level, requires_role003, requester_id, requester_name,
                    reason, created_at, updated_at, expires_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'snapshot', 0, ?, ?, ?, '发起人', '测试审批', ?, ?, ?)
                """, id, tenantId, communityId, finance ? "COLLECTION_RESUME" : "WORK_ORDER_ASSIGNMENT",
                finance ? "collectionTask" : "workOrder", UUID.randomUUID(), riskLevel, finance, requesterId,
                Timestamp.from(createdAt), Timestamp.from(createdAt), Timestamp.from(Instant.now().plusSeconds(86400)));
        return id;
    }

    @org.junit.jupiter.api.AfterEach
    void clearSecurity() { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
}
