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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.propertyagent.server.shared.BusinessException;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ApprovalIntegrationTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");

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
        assertEquals(0, approvals.countVisiblePending());
    }

    @org.junit.jupiter.api.AfterEach
    void clearSecurity() { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
}
