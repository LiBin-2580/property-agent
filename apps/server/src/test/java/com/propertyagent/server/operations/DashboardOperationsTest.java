package com.propertyagent.server.operations;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.application.DashboardQueryService;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.operations.repository.AuditEventRepository.DashboardActivityRow;
import com.propertyagent.server.operations.repository.AuditEventRepository.DomainPredicate;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 使用真实路由、安全和审计域裁剪，模拟底层数据与故障。 */
@SpringJUnitWebConfig(DashboardBriefingExportTest.Config.class)
class DashboardOperationsTest {
    private static final String PATH = "/api/v1/dashboard/operations";
    private static final String EXPECTED_SCOPE = "X-Expected-Overview-Scope";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OPERATOR = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant AS_OF = Instant.parse("2026-11-15T16:05:06Z");
    private static final Instant SHANGHAI_DAY_START = Instant.parse("2026-11-15T16:00:00Z");

    @Autowired private WebApplicationContext context;
    @Autowired private DashboardQueryService dashboard;
    @Autowired private AuditEventRepository audits;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(dashboard, audits);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void usesOnlyAuthorizedFactsAndComputesThreeHealthStates() throws Exception {
        var hiddenScope = new DashboardSummaryResponse.PausedAgent("private-object-id", "private-reason");
        var amount = new DashboardSummaryResponse.ArrearsSummary(2, "9999.99");
        var summary = new DashboardSummaryResponse(0, 0, 2, 4, List.of(hiddenScope), amount, List.of());
        givenSummary(summary, "pendingWorkItems", "overdueWorkOrders");
        mvc.perform(get(PATH).with(actor("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.health").value("NO_ALERT"))
                .andExpect(jsonPath("$.facts[*].metric", contains("PENDING_WORK_ITEMS", "OVERDUE_WORK_ORDERS")))
                .andExpect(jsonPath("$.facts[*].count", contains(0, 0)))
                .andExpect(jsonPath("$.activity.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.activity.items").isEmpty());

        givenSummary(new DashboardSummaryResponse(0, 0, 2, 4, null, amount, List.of()),
                "pendingWorkItems", "pendingApprovals", "activeDisputes", "pausedAgents", "arrearsSummary");
        var positive = mvc.perform(get(PATH).with(actor("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.health").value("ATTENTION"))
                .andExpect(jsonPath("$.facts[*].metric",
                        contains("PENDING_WORK_ITEMS", "PENDING_APPROVALS", "ACTIVE_DISPUTES", "PAUSED_AGENTS", "ARREARS_BILLS")))
                .andExpect(jsonPath("$.facts[3].count").hasJsonPath())
                .andExpect(jsonPath("$.facts[3].count").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.facts[4].count").value(2))
                .andReturn().getResponse();
        assertThat(positive.getContentAsString()).doesNotContain("9999.99", "private-object-id", "private-reason");

        givenSummary(new DashboardSummaryResponse(0, 0, 2, 0, null, amount, List.of()), "activeDisputes", "pausedAgents");
        mvc.perform(get(PATH).with(actor("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.health").value("UNAVAILABLE"));

        givenSummary(summary, "pendingWorkItems");
        mvc.perform(get(PATH).with(actor("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.health").value("UNAVAILABLE"));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void readsTheShanghaiDayInTheTrustedCommunityWithTheExistingMultiRoleAuditScope() throws Exception {
        givenSummary(new DashboardSummaryResponse(0, 0, 0, 0, List.of(), null, List.of()), "pendingWorkItems");
        var first = new DashboardActivityRow("BATCH_WORK_ORDER_ASSIGNED", AS_OF);
        var second = new DashboardActivityRow("STAFF_CONVERSATION_CREATED", SHANGHAI_DAY_START);
        when(audits.selectDashboardActivity(eq(TENANT), eq(COMMUNITY), anyList(), eq(SHANGHAI_DAY_START), eq(AS_OF)))
                .thenReturn(List.of(first, second, second));
        mvc.perform(get(PATH).with(actor("ROLE-004", "ROLE-002", "ROLE-004"))
                        .header(EXPECTED_SCOPE, OPERATOR + "/" + TENANT + "/" + COMMUNITY + "/ROLE-002,ROLE-004")
                        .header("X-Tenant-Id", UUID.randomUUID()).header("X-Community-Id", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activity.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.activity.items[*].type", contains(
                        "BATCH_WORK_ORDER_ASSIGNED", "STAFF_CONVERSATION_CREATED", "STAFF_CONVERSATION_CREATED")))
                .andExpect(jsonPath("$.activity.items[0].occurredAt").hasJsonPath())
                .andExpect(jsonPath("$.activity.items[0].id").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.activity.items[0].actorId").doesNotHaveJsonPath());

        ArgumentCaptor<List<DomainPredicate>> predicates = ArgumentCaptor.forClass((Class) List.class);
        verify(audits).selectDashboardActivity(
                eq(TENANT), eq(COMMUNITY), predicates.capture(), eq(SHANGHAI_DAY_START), eq(AS_OF));
        assertThat(predicates.getValue()).containsExactlyInAnyOrder(
                DomainPredicate.of(AuditEventService.DOMAIN_CUSTOMER_SERVICE),
                DomainPredicate.withActorOrSubject(AuditEventService.DOMAIN_WORK_ORDER, OPERATOR),
                DomainPredicate.withActor(AuditEventService.DOMAIN_SECURITY, OPERATOR));
    }

    @Test
    void reportsSummaryAndActivityFailuresIndependently() throws Exception {
        givenSummary(new DashboardSummaryResponse(0, 1, 0, 0, List.of(), null, List.of()), "overdueWorkOrders");
        when(audits.selectDashboardActivity(eq(TENANT), eq(COMMUNITY), anyList(), any(), any()))
                .thenThrow(new IllegalStateException("private audit failure"));
        mvc.perform(get(PATH).with(actor("ROLE-004")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.health").value("ATTENTION"))
                .andExpect(jsonPath("$.facts[0].count").value(1))
                .andExpect(jsonPath("$.activity.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.activity.items").isEmpty());

        reset(audits);
        when(dashboard.getBriefingSummary()).thenThrow(new IllegalStateException("private summary failure"));
        when(audits.selectDashboardActivity(eq(TENANT), eq(COMMUNITY), anyList(), any(), any()))
                .thenReturn(List.of(new DashboardActivityRow("COLLECTION_TASK_CREATED", AS_OF)));
        mvc.perform(get(PATH).with(actor("ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.health").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.facts").isEmpty())
                .andExpect(jsonPath("$.activity.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.activity.items[0].type").value("COLLECTION_TASK_CREATED"));
    }

    @Test
    void deniesVisitorsAndOwnersBeforeQuerying() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).with(actor("ROLE-005"))).andExpect(status().isForbidden());
        verifyNoInteractions(dashboard, audits);
    }

    @Test
    void deniesMismatchedOverviewScopeBeforeQuerying() throws Exception {
        for (String expected : List.of(
                UUID.randomUUID() + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001",
                OPERATOR + "/" + TENANT + "/" + UUID.randomUUID() + "/ROLE-001",
                OPERATOR + "/" + TENANT + "/" + COMMUNITY + "/ROLE-002",
                "")) {
            mvc.perform(get(PATH).with(actor("ROLE-001")).header(EXPECTED_SCOPE, expected))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                    .andExpect(jsonPath("$.facts").doesNotExist());
        }
        verifyNoInteractions(dashboard, audits);
    }

    private void givenSummary(DashboardSummaryResponse summary, String... metricKeys) {
        when(dashboard.getBriefingSummary())
                .thenReturn(new DashboardQueryService.BriefingSummary(summary, Set.of(metricKeys)));
    }

    private static RequestPostProcessor actor(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-staff", null,
                Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList());
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, OPERATOR));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        return securityContext(context);
    }
}
