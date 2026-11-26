package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.dto.DashboardOperationsResponse;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse.Activity;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse.ActivityItem;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse.ActivityStatus;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse.Fact;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse.Health;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse.Metric;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class DashboardOperationsService {
    private static final Logger log = LoggerFactory.getLogger(DashboardOperationsService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Set<Metric> HEALTH_SIGNALS =
            Set.of(Metric.OVERDUE_WORK_ORDERS, Metric.ACTIVE_DISPUTES, Metric.PAUSED_AGENTS);

    private final DashboardQueryService dashboardQueryService;
    private final AuditEventQueryService auditEventQueryService;
    private final Clock clock;

    public DashboardOperationsService(DashboardQueryService dashboardQueryService,
                                      AuditEventQueryService auditEventQueryService, Clock clock) {
        this.dashboardQueryService = dashboardQueryService;
        this.auditEventQueryService = auditEventQueryService;
        this.clock = clock;
    }

    // 摘要和动态分别执行只读事务，单边失败不影响另一路结果。
    public DashboardOperationsResponse getOperations() {
        TenantContext context = requireContext();
        return response(context, currentRoles(), readFacts());
    }

    /** 供内部只读工具显式传入角色，不依赖 SecurityContext。 */
    public DashboardOperationsResponse getOperations(Set<String> roles) {
        TenantContext context = requireContext();
        return response(context, roles, readFacts(roles));
    }

    private static TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null || context.tenantId() == null || context.communityId() == null
                || context.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "缺少可信内部账号上下文");
        }
        return context;
    }

    private static Set<String> currentRoles() {
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (authentication == null) return Set.of();
        return authentication.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .collect(java.util.stream.Collectors.toSet());
    }

    private DashboardOperationsResponse response(
            TenantContext context, Set<String> roles, List<Fact> facts) {
        Instant asOf = clock.instant();
        return new DashboardOperationsResponse(
                asOf, health(facts), facts, readActivity(context, roles, asOf));
    }

    private List<Fact> readFacts() {
        try {
            return facts(dashboardQueryService.getBriefingSummary());
        } catch (RuntimeException exception) {
            return unavailableFacts(exception);
        }
    }

    private List<Fact> readFacts(Set<String> roles) {
        try {
            return facts(dashboardQueryService.getBriefingSummary(roles));
        } catch (RuntimeException exception) {
            return unavailableFacts(exception);
        }
    }

    private static List<Fact> unavailableFacts(RuntimeException exception) {
        log.warn("dashboard_operations_facts_unavailable errorType={}", exception.getClass().getSimpleName());
        return List.of();
    }

    private static List<Fact> facts(DashboardQueryService.BriefingSummary briefing) {
        var summary = briefing.summary();
        Set<String> applicable = briefing.applicableMetrics();
        var facts = new ArrayList<Fact>(6);
        addFact(facts, applicable, "pendingWorkItems", Metric.PENDING_WORK_ITEMS, summary.pendingWorkItems());
        addFact(facts, applicable, "overdueWorkOrders", Metric.OVERDUE_WORK_ORDERS, summary.overdueWorkOrders());
        addFact(facts, applicable, "pendingApprovals", Metric.PENDING_APPROVALS, summary.pendingApprovals());
        addFact(facts, applicable, "activeDisputes", Metric.ACTIVE_DISPUTES, summary.activeDisputes());
        addFact(facts, applicable, "pausedAgents", Metric.PAUSED_AGENTS,
                summary.pausedAgents() == null ? null : summary.pausedAgents().size());
        addFact(facts, applicable, "arrearsSummary", Metric.ARREARS_BILLS,
                summary.arrearsSummary() == null ? null : summary.arrearsSummary().count());
        return List.copyOf(facts);
    }

    private static void addFact(List<Fact> facts, Set<String> applicable, String key, Metric metric, Integer count) {
        if (applicable.contains(key)) {
            facts.add(new Fact(metric, count != null && count >= 0 ? count : null));
        }
    }

    private static Health health(List<Fact> facts) {
        var signals = facts.stream().filter(fact -> HEALTH_SIGNALS.contains(fact.metric())).toList();
        if (signals.stream().anyMatch(fact -> fact.count() != null && fact.count() > 0)) {
            return Health.ATTENTION;
        }
        if (signals.isEmpty() || signals.stream().anyMatch(fact -> fact.count() == null)) {
            return Health.UNAVAILABLE;
        }
        return Health.NO_ALERT;
    }

    private Activity readActivity(TenantContext context, Set<String> roles, Instant asOf) {
        Instant dayStart = asOf.atZone(SHANGHAI).toLocalDate().atStartOfDay(SHANGHAI).toInstant();
        try {
            var items = auditEventQueryService.listDashboardActivity(context, roles, dayStart, asOf).stream()
                    .map(row -> new ActivityItem(row.type(), row.occurredAt()))
                    .toList();
            return new Activity(ActivityStatus.AVAILABLE, items);
        } catch (RuntimeException exception) {
            log.warn("dashboard_operations_activity_unavailable errorType={}", exception.getClass().getSimpleName());
            return new Activity(ActivityStatus.UNAVAILABLE, List.of());
        }
    }
}
