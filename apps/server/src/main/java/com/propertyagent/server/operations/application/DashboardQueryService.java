package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.DashboardArrearsSummary;
import com.propertyagent.server.operations.api.DashboardContext;
import com.propertyagent.server.operations.api.DashboardMetricContributor;
import com.propertyagent.server.operations.api.DashboardMetricResult;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Dashboard 查询服务（M8-4d）。
 *
 * <p>通过 DashboardMetricContributor SPI 收集各模块指标。
 * 贡献者失败不影响其他指标；失败指标为 null + unavailableMetrics。</p>
 *
 * <p>事务入口显式注入 RLS GUC，确保 JdbcTemplate 贡献者（如 OverdueWorkOrders、
 * ArrearsSummary、ActiveDisputes）在同一事务内能看到正确的 Tenant/Community 数据。</p>
 */
@Service
public class DashboardQueryService {

    private static final Logger log = LoggerFactory.getLogger(DashboardQueryService.class);

    /** P009 定义的六项看板指标。 */
    private static final List<String> EXPECTED_METRICS = List.of(
            "pendingWorkItems", "overdueWorkOrders", "pendingApprovals",
            "activeDisputes", "pausedAgents", "arrearsSummary");

    private final Map<String, DashboardMetricContributor> contributors;
    private final JdbcTemplate jdbc;

    public DashboardQueryService(List<DashboardMetricContributor> contributorList, JdbcTemplate jdbc) {
        this.contributors = new HashMap<>();
        for (DashboardMetricContributor c : contributorList) {
            this.contributors.put(c.metricKey(), c);
        }
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary() {
        return getSummary(getRoles());
    }

    /** 供内部只读工具显式传入角色，不依赖 SecurityContext。 */
    @Transactional(readOnly = true)
    public DashboardSummaryResponse getSummary(Set<String> roles) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return emptySummary();
        }
        return readSummary(ctx, dashboardContext(ctx, roles));
    }

    /** 简报和运营事实的各项指标共用同一数据库快照。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BriefingSummary getBriefingSummary() {
        return getBriefingSummary(getRoles());
    }

    /** 供内部只读工具显式传入角色，不依赖 SecurityContext。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BriefingSummary getBriefingSummary(Set<String> roles) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return new BriefingSummary(emptySummary(), Set.of());
        }
        DashboardContext dashCtx = dashboardContext(ctx, roles);
        Set<String> applicableMetrics = contributors.entrySet().stream()
                .filter(entry -> entry.getValue().isApplicable(dashCtx))
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        return new BriefingSummary(readSummary(ctx, dashCtx), applicableMetrics);
    }

    private static DashboardContext dashboardContext(TenantContext ctx, Set<String> roles) {
        return new DashboardContext(ctx.tenantId(), ctx.communityId(), ctx.operatorId(),
                roles, resolveAllowedDomains(roles));
    }

    private DashboardSummaryResponse readSummary(TenantContext ctx, DashboardContext dashCtx) {
        // 显式注入 RLS GUC — JdbcTemplate 贡献者不经过 MyBatis TenantSqlInterceptor
        // 失败时全部指标标记 unavailable，不伪造 0
        try {
            ensureRlsContext(ctx);
        } catch (Exception ex) {
            log.error("ensureRlsContext_failed — all dashboard metrics unavailable error={}", ex.getMessage());
            return rlsFailureSummary();
        }

        // 收集所有指标
        Map<String, DashboardMetricResult> results = new HashMap<>();
        for (Map.Entry<String, DashboardMetricContributor> entry : contributors.entrySet()) {
            try {
                results.put(entry.getKey(), entry.getValue().contribute(dashCtx));
            } catch (Exception ex) {
                log.warn("dashboard_metric_failed metric={} error={}", entry.getKey(), ex.getMessage());
                results.put(entry.getKey(), DashboardMetricResult.failure("CONTRIBUTOR_ERROR", ex.getMessage()));
            }
        }

        // 构建响应
        Integer pendingWorkItems = extractInt(results.get("pendingWorkItems"));
        Integer overdueWorkOrders = extractInt(results.get("overdueWorkOrders"));
        Integer pendingApprovals = extractInt(results.get("pendingApprovals"));
        Integer activeDisputes = extractInt(results.get("activeDisputes"));
        List<DashboardSummaryResponse.PausedAgent> pausedAgents = extractPausedAgents(results.get("pausedAgents"));
        DashboardSummaryResponse.ArrearsSummary arrears = extractArrears(results.get("arrearsSummary"));

        // 收集不可用指标（贡献者失败或未注册）
        List<DashboardSummaryResponse.UnavailableMetric> unavailable = new ArrayList<>();
        for (Map.Entry<String, DashboardMetricResult> entry : results.entrySet()) {
            if (!entry.getValue().isSuccess()) {
                unavailable.add(new DashboardSummaryResponse.UnavailableMetric(
                        entry.getKey(), entry.getValue().code(), entry.getValue().error()));
            }
        }
        for (String expectedKey : EXPECTED_METRICS) {
            if (!results.containsKey(expectedKey)) {
                unavailable.add(new DashboardSummaryResponse.UnavailableMetric(
                        expectedKey, "CONTRIBUTOR_NOT_REGISTERED",
                        "指标 " + expectedKey + " 的贡献者未注册"));
            }
        }

        return new DashboardSummaryResponse(
                pendingWorkItems, overdueWorkOrders, pendingApprovals,
                activeDisputes, pausedAgents, arrears, unavailable);
    }

    /**
     * 显式注入 RLS GUC — 与 TenantSqlInjector 相同逻辑。
     * TenantSqlInterceptor 是 MyBatis InnerInterceptor，JdbcTemplate 查询不触发。
     * 必须在事务入口手动设置，确保所有 JdbcTemplate 贡献者在 RLS 下可见正确数据。
     */
    private void ensureRlsContext(TenantContext ctx) {
        jdbc.queryForObject("SELECT set_config(?, ?, true)", String.class,
                "app.tenant_id", ctx.tenantId().toString());
        jdbc.queryForObject("SELECT set_config(?, ?, true)", String.class,
                "app.community_id", ctx.communityId() == null ? "" : ctx.communityId().toString());
    }

    @SuppressWarnings("unchecked")
    private static Integer extractInt(DashboardMetricResult result) {
        if (result == null || !result.isSuccess() || result.value() == null) return null;
        if (result.value() instanceof Number n) return n.intValue();
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<DashboardSummaryResponse.PausedAgent> extractPausedAgents(DashboardMetricResult result) {
        if (result == null || !result.isSuccess() || result.value() == null) return null;
        if (result.value() instanceof List<?> list) {
            return list.stream().map(item -> {
                if (item instanceof DashboardSummaryResponse.PausedAgent pa) return pa;
                try {
                    var scopeName = item.getClass().getMethod("scopeName").invoke(item);
                    var reason = item.getClass().getMethod("reason").invoke(item);
                    return new DashboardSummaryResponse.PausedAgent(
                            scopeName != null ? scopeName.toString() : null,
                            reason != null ? reason.toString() : null);
                } catch (Exception e) {
                    return null;
                }
            }).filter(java.util.Objects::nonNull).toList();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static DashboardSummaryResponse.ArrearsSummary extractArrears(DashboardMetricResult result) {
        if (result == null || !result.isSuccess() || result.value() == null) return null;
        if (result.value() instanceof DashboardSummaryResponse.ArrearsSummary a) return a;
        if (result.value() instanceof DashboardArrearsSummary a) {
            return new DashboardSummaryResponse.ArrearsSummary(a.count(), a.amount());
        }
        return null;
    }

    private static Set<String> getRoles() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return Set.of();
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    private static Set<String> resolveAllowedDomains(Set<String> roles) {
        if (roles.contains("ROLE-001")) return null;
        Set<String> domains = new HashSet<>();
        if (roles.contains("ROLE-002")) domains.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        if (roles.contains("ROLE-003")) {
            domains.add(AuditEventService.DOMAIN_BILLING);
            domains.add(AuditEventService.DOMAIN_COLLECTION);
        }
        if (roles.contains("ROLE-004")) domains.add(AuditEventService.DOMAIN_WORK_ORDER);
        return domains;
    }

    private static DashboardSummaryResponse emptySummary() {
        return new DashboardSummaryResponse(null, null, null, null, null, null, List.of());
    }

    /** RLS 初始化失败：六项指标全部为 null，全部标记 unavailable。 */
    private static DashboardSummaryResponse rlsFailureSummary() {
        List<DashboardSummaryResponse.UnavailableMetric> unavailable = EXPECTED_METRICS.stream()
                .map(key -> new DashboardSummaryResponse.UnavailableMetric(
                        key, "RLS_CONTEXT_ERROR", "租户上下文注入失败，指标不可用"))
                .toList();
        return new DashboardSummaryResponse(null, null, null, null, null, null, unavailable);
    }

    public record BriefingSummary(DashboardSummaryResponse summary, Set<String> applicableMetrics) {}
}
