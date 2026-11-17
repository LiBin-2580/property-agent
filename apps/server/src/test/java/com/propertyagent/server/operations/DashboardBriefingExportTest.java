package com.propertyagent.server.operations;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.propertyagent.server.agentbridge.application.PausedAgentsContributor;
import com.propertyagent.server.agentbridge.domain.AgentControl;
import com.propertyagent.server.agentbridge.repository.AgentControlMapper;
import com.propertyagent.server.approval.application.ApprovalRequestApplicationService;
import com.propertyagent.server.approval.application.PendingApprovalsContributor;
import com.propertyagent.server.approval.repository.ApprovalRequestRepository;
import com.propertyagent.server.billing.application.ArrearsSummaryContributor;
import com.propertyagent.server.collection.application.ActiveDisputesContributor;
import com.propertyagent.server.config.GlobalExceptionHandler;
import com.propertyagent.server.config.SecurityConfig;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.application.AuditEventQueryService;
import com.propertyagent.server.operations.application.DashboardBriefingExportService;
import com.propertyagent.server.operations.application.DashboardOperationsService;
import com.propertyagent.server.operations.application.DashboardQueryService;
import com.propertyagent.server.operations.application.PendingWorkItemsContributor;
import com.propertyagent.server.operations.controller.DashboardController;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import com.propertyagent.server.shared.HmacServiceAuthFilter;
import com.propertyagent.server.shared.NonceStore;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.application.OverdueWorkOrdersContributor;
import jakarta.servlet.http.Cookie;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Savepoint;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 真实 MVC 路由、安全链、CSV 与审计门槛，模拟数据源。 */
@SpringJUnitWebConfig(DashboardBriefingExportTest.Config.class)
class DashboardBriefingExportTest {
    private static final String PATH = "/api/v1/dashboard/summary/export";
    private static final String EXPECTED_SCOPE = "X-Expected-Overview-Scope";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OPERATOR = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant GENERATED_AT = Instant.parse("2026-11-15T16:05:06Z");
    private static final String SHANGHAI_CSV_STAMP = "2026-11-16T00:05:06+08:00";
    private static final String CSV_HEADER = "\uFEFF\"生成时间（上海时间）\",\"指标\",\"数值\",\"状态\"\r\n";
    private static final Set<String> ALL_METRICS = Set.of("pendingWorkItems", "overdueWorkOrders",
            "pendingApprovals", "activeDisputes", "pausedAgents", "arrearsSummary");

    @Autowired private WebApplicationContext context;
    @Autowired private DashboardQueryService dashboard;
    @Autowired private AuditEventService audit;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(dashboard, audit);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void exportsOnlyAuthorizedMetricsAndAuditsBeforeReturningTheAttachment() throws Exception {
        when(dashboard.getBriefingSummary()).thenAnswer(invocation -> {
            assertThat(TenantContext.current()).isEqualTo(new TenantContext(TENANT, COMMUNITY, OPERATOR));
            assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                    .extracting(Object::toString).containsExactly("ROLE-003");
            var summary = new DashboardSummaryResponse(0, 0, 2, null,
                    List.of(new DashboardSummaryResponse.PausedAgent("sensitive-scope-id", "sensitive-reason")),
                    new DashboardSummaryResponse.ArrearsSummary(3, "128.50"),
                    List.of(new DashboardSummaryResponse.UnavailableMetric("activeDisputes",
                            "QUERY_ERROR", "sensitive-error-details")));
            return new DashboardQueryService.BriefingSummary(summary,
                    Set.of("pendingWorkItems", "pendingApprovals", "activeDisputes", "pausedAgents", "arrearsSummary"));
        });

        var response = mvc.perform(post(PATH).with(actor("ROLE-003")).with(xsrf())
                        .header(EXPECTED_SCOPE, OPERATOR + "/" + TENANT + "/" + COMMUNITY + "/ROLE-003")
                        .header("X-Tenant-Id", UUID.randomUUID())
                        .header("X-Community-Id", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/csv; charset=utf-8"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"dashboard-briefing-20261116000506.csv\""))
                .andReturn().getResponse();
        String body = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(body).isEqualTo(CSV_HEADER
                + row("我的待办", "0", "可用")
                + row("当前账号待审批", "2", "可用")
                + row("服务争议", "", "不可用")
                + row("暂停范围数量", "1", "可用")
                + row("欠费账单笔数", "3", "可用")
                + row("欠费金额（元）", "128.50", "可用"));

        var auditEvent = ArgumentCaptor.forClass(OperationsEvent.class);
        var order = inOrder(dashboard, audit);
        order.verify(dashboard).getBriefingSummary();
        order.verify(audit).appendIsolated(auditEvent.capture());
        var event = auditEvent.getValue();
        assertThat(event.tenantId()).isEqualTo(TENANT);
        assertThat(event.communityId()).isEqualTo(COMMUNITY);
        assertThat(event.actorId()).isEqualTo(OPERATOR);
        assertThat(event.occurredAt()).isEqualTo(GENERATED_AT);
        assertThat(event.action()).isEqualTo("DASHBOARD_BRIEFING_EXPORTED");
        assertThat(event.result()).isEqualTo(AuditEventService.RESULT_SUCCESS);
        assertThat(event.reason()).isNull();
        assertThat(event.context()).containsExactlyInAnyOrderEntriesOf(Map.of("rowCount", 6, "unavailableCount", 1L));
    }

    @Test
    void usesRealContributorVisibilityForEachDashboardRoleAndCombinedRoles() throws Exception {
        // 模拟 mapper 时也要像实际 MyBatis 启动一样初始化 lambda 列映射。
        if (TableInfoHelper.getTableInfo(AgentControl.class) == null) {
            var mapper = new MapperBuilderAssistant(new MybatisConfiguration(), "dashboard-briefing-test");
            TableInfoHelper.initTableInfo(mapper, AgentControl.class);
        }
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForMap(anyString(), eq(TENANT))).thenThrow(new IllegalStateException("private-billing-failure"));
        var approvals = new ApprovalRequestApplicationService(mock(ApprovalRequestRepository.class),
                null, jdbc, null, null, null, null);
        var actualDashboard = new DashboardQueryService(List.of(
                new PendingWorkItemsContributor(mock(WorkItemRepository.class)), new OverdueWorkOrdersContributor(jdbc),
                new PendingApprovalsContributor(approvals), new ActiveDisputesContributor(jdbc),
                new PausedAgentsContributor(mock(AgentControlMapper.class)), new ArrearsSummaryContributor(jdbc)), jdbc);
        when(dashboard.getBriefingSummary()).thenAnswer(invocation -> {
            var briefing = actualDashboard.getBriefingSummary();
            assertThat(briefing.summary().unavailableMetrics())
                    .allSatisfy(metric -> assertThat(metric.metric()).as(metric.message()).isEqualTo("arrearsSummary"));
            return briefing;
        });

        String workItems = row("我的待办", "0", "可用");
        String overdue = row("超时工单", "0", "可用");
        String pending = row("当前账号待审批", "0", "可用");
        String disputes = row("服务争议", "0", "可用");
        String pauses = row("暂停范围数量", "0", "可用");
        String arrears = row("欠费账单笔数", "", "不可用") + row("欠费金额（元）", "", "不可用");
        record RoleFixture(List<String> roles, String rows, int rowCount, long unavailableCount) {}
        var fixtures = List.of(
                new RoleFixture(List.of("ROLE-001"), workItems + overdue + pending + disputes + pauses + arrears, 7, 2),
                new RoleFixture(List.of("ROLE-002"), workItems + pending + pauses, 3, 0),
                new RoleFixture(List.of("ROLE-003"), workItems + pending + disputes + pauses + arrears, 6, 2),
                new RoleFixture(List.of("ROLE-004"), workItems + overdue, 2, 0),
                new RoleFixture(List.of("ROLE-002", "ROLE-004"), workItems + overdue + pending + pauses, 4, 0));
        for (var fixture : fixtures) {
            var response = mvc.perform(post(PATH).with(actor(fixture.roles().toArray(String[]::new))).with(xsrf()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8))
                    .as("CSV for %s", fixture.roles())
                    .isEqualTo(CSV_HEADER + fixture.rows());
        }

        var auditEvents = ArgumentCaptor.forClass(OperationsEvent.class);
        verify(audit, times(fixtures.size())).appendIsolated(auditEvents.capture());
        assertThat(auditEvents.getAllValues()).extracting(OperationsEvent::context)
                .containsExactlyElementsOf(fixtures.stream()
                        .map(fixture -> Map.<String, Object>of(
                                "rowCount", fixture.rowCount(), "unavailableCount", fixture.unavailableCount()))
                        .toList());
    }

    @Test
    void commitsTheRepeatableReadSnapshotBeforeAuditingWhenApprovalCountRollsBack() throws Exception {
        var dataSource = mock(DataSource.class);
        var connection = mock(Connection.class);
        var metadata = mock(DatabaseMetaData.class);
        var savepoint = mock(Savepoint.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.supportsSavepoints()).thenReturn(true);
        when(connection.setSavepoint(anyString())).thenReturn(savepoint);
        var transactionManager = new JdbcTransactionManager(dataSource);

        var approvalRepository = mock(ApprovalRequestRepository.class);
        when(approvalRepository.count(any())).thenThrow(new DataAccessResourceFailureException("approval-count-failed"));
        var jdbc = mock(JdbcTemplate.class);
        var approvals = transactional(new ApprovalRequestApplicationService(approvalRepository,
                null, jdbc, null, null, null, null), transactionManager);
        var realDashboard = transactional(new DashboardQueryService(List.of(
                new PendingWorkItemsContributor(mock(WorkItemRepository.class)),
                new PendingApprovalsContributor(approvals)), jdbc), transactionManager);
        when(dashboard.getBriefingSummary()).thenAnswer(invocation -> realDashboard.getBriefingSummary());

        mvc.perform(post(PATH).with(actor("ROLE-001")).with(xsrf()))
                .andExpect(status().isOk())
                .andExpect(content().bytes((CSV_HEADER + row("我的待办", "0", "可用")
                        + row("当前账号待审批", "", "不可用")).getBytes(StandardCharsets.UTF_8)));
        var transaction = inOrder(connection, audit);
        transaction.verify(connection).setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        transaction.verify(connection).rollback(savepoint);
        transaction.verify(connection).commit();
        transaction.verify(connection).setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        transaction.verify(audit).appendIsolated(any());
    }

    @Test
    void rejectsVisitorOwnerAndMissingCsrfBeforeReadingMetrics() throws Exception {
        mvc.perform(post(PATH).with(xsrf())).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).with(actor("ROLE-005")).with(xsrf())).andExpect(status().isForbidden());
        mvc.perform(post(PATH).with(actor("ROLE-001"))).andExpect(status().isForbidden());
        verifyNoInteractions(dashboard, audit);
    }

    @Test
    void deniesMismatchedOverviewScopeBeforeReadingMetricsOrCreatingAnExport() throws Exception {
        var summary = new DashboardSummaryResponse(0, 0, 0, 0, List.of(), null, List.of());
        when(dashboard.getBriefingSummary()).thenReturn(new DashboardQueryService.BriefingSummary(summary, ALL_METRICS));
        for (String expected : List.of(
                UUID.randomUUID() + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001",
                OPERATOR + "/" + TENANT + "/" + UUID.randomUUID() + "/ROLE-001",
                OPERATOR + "/" + TENANT + "/" + COMMUNITY + "/ROLE-003")) {
            mvc.perform(post(PATH).with(actor("ROLE-001")).with(xsrf()).header(EXPECTED_SCOPE, expected))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                    .andExpect(jsonPath("$.code").value("DASHBOARD_SESSION_CHANGED"));
        }
        verifyNoInteractions(dashboard, audit);
    }

    @Test
    void auditFailureReturnsOnlyProblemJson() throws Exception {
        var summary = new DashboardSummaryResponse(1, 1, 1, 1, List.of(), null, List.of());
        when(dashboard.getBriefingSummary()).thenReturn(new DashboardQueryService.BriefingSummary(summary, ALL_METRICS));
        doThrow(new IllegalStateException("private-audit-failure")).when(audit).appendIsolated(any());
        mvc.perform(post(PATH).with(actor("ROLE-001")).with(xsrf()))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("导出审计写入失败，未生成文件"));
    }

    @Test
    void recordsGenerationFailureWithoutReturningAttachment() throws Exception {
        when(dashboard.getBriefingSummary()).thenThrow(new IllegalStateException("private-query-failure"));
        mvc.perform(post(PATH).with(actor("ROLE-001")).with(xsrf()))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.detail").value("看板简报生成失败"));
        var auditEvent = ArgumentCaptor.forClass(OperationsEvent.class);
        verify(audit).appendIsolated(auditEvent.capture());
        assertThat(auditEvent.getValue().result()).isEqualTo(AuditEventService.RESULT_FAILURE);
        assertThat(auditEvent.getValue().context()).containsExactlyInAnyOrderEntriesOf(Map.of("rowCount", 0, "unavailableCount", 0L));
    }

    @Test
    void marksInvalidAggregateValuesUnavailableWithoutSerializingArbitraryText() throws Exception {
        var summary = new DashboardSummaryResponse(0, -1, 0, 0, null,
                new DashboardSummaryResponse.ArrearsSummary(2, "=unsafe-formula"), List.of());
        when(dashboard.getBriefingSummary()).thenReturn(new DashboardQueryService.BriefingSummary(summary, ALL_METRICS));
        mvc.perform(post(PATH).with(actor("ROLE-001")).with(xsrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(row("欠费金额（元）", "", "不可用"))))
                .andExpect(content().string(containsString(row("超时工单", "", "不可用"))));
    }

    private static String row(String metric, String value, String state) {
        return "\"" + SHANGHAI_CSV_STAMP + "\",\"" + metric + "\",\"" + value + "\",\"" + state + "\"\r\n";
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T target, JdbcTransactionManager transactionManager) {
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    private static RequestPostProcessor xsrf() {
        return request -> {
            request.setCookies(new Cookie("XSRF-TOKEN", "briefing-csrf-fixture"));
            request.addHeader("X-XSRF-TOKEN", "briefing-csrf-fixture");
            return request;
        };
    }

    private static RequestPostProcessor actor(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-staff", null,
                Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList());
        auth.setDetails(new TenantContext(TENANT, COMMUNITY, OPERATOR));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        return securityContext(context);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, GlobalExceptionHandler.class, DashboardController.class,
            DashboardBriefingExportService.class, DashboardOperationsService.class, AuditEventQueryService.class})
    static class Config {
        @Bean HmacServiceAuthFilter hmacServiceAuthFilter() {
            return new HmacServiceAuthFilter(mock(NonceStore.class), "test-signing-key", "");
        }

        @Bean AccessDeniedHandlerImpl internalAccountAccessDeniedHandler() {
            return new AccessDeniedHandlerImpl();
        }

        @Bean DashboardQueryService dashboard() {
            return mock(DashboardQueryService.class);
        }

        @Bean AuditEventService audit() {
            return mock(AuditEventService.class);
        }

        @Bean AuditEventRepository auditEvents() {
            return mock(AuditEventRepository.class);
        }

        @Bean Clock clock() {
            return Clock.fixed(GENERATED_AT, ZoneOffset.UTC);
        }
    }
}
