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
import java.util.UUID;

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

    @org.junit.jupiter.api.AfterEach
    void clearSecurity() { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
}
