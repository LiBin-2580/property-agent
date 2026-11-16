package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class DashboardBriefingExportService {

    private static final Logger log = LoggerFactory.getLogger(DashboardBriefingExportService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter GENERATION_TIME = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(SHANGHAI);
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(SHANGHAI);
    private static final Set<String> DASHBOARD_ROLES = Set.of("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004");
    private static final Pattern MONEY = Pattern.compile("[0-9]+(?:\\.[0-9]{1,2})?");

    private final DashboardQueryService dashboardQueryService;
    private final AuditEventService auditEventService;
    private final Clock clock;

    public DashboardBriefingExportService(DashboardQueryService dashboardQueryService,
                                         AuditEventService auditEventService,
                                         Clock clock) {
        this.dashboardQueryService = dashboardQueryService;
        this.auditEventService = auditEventService;
        this.clock = clock;
    }

    public ExportFile export() {
        TenantContext context = requireDashboardActor();
        Instant generatedAt = clock.instant();
        UUID requestId = UUID.randomUUID();
        List<Metric> metrics;
        byte[] csv;

        try {
            metrics = exportedMetrics(dashboardQueryService.getBriefingSummary());
            csv = encode(metrics, GENERATION_TIME.format(generatedAt));
        } catch (RuntimeException exception) {
            log.warn("dashboard_briefing_export_failed requestId={} errorType={}",
                    requestId, exception.getClass().getSimpleName());
            appendAudit(context, generatedAt, requestId, AuditEventService.RESULT_FAILURE, 0, 0);
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, "看板简报生成失败");
        }

        long unavailableCount = metrics.stream().filter(metric -> metric.value() == null).count();
        appendAudit(context, generatedAt, requestId, AuditEventService.RESULT_SUCCESS, metrics.size(), unavailableCount);
        return new ExportFile(csv, "dashboard-briefing-" + FILE_TIME.format(generatedAt) + ".csv");
    }

    private static TenantContext requireDashboardActor() {
        TenantContext context = TenantContext.current();
        if (context == null || context.tenantId() == null || context.communityId() == null
                || context.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "缺少可信内部账号上下文");
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getAuthorities().stream()
                .noneMatch(authority -> DASHBOARD_ROLES.contains(authority.getAuthority()))) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权导出看板简报");
        }
        return context;
    }

    private static List<Metric> exportedMetrics(DashboardQueryService.BriefingSummary briefing) {
        var summary = briefing.summary();
        var arrears = summary.arrearsSummary();
        return Stream.of(
                new Metric("pendingWorkItems", "我的待办", count(summary.pendingWorkItems())),
                new Metric("overdueWorkOrders", "超时工单", count(summary.overdueWorkOrders())),
                new Metric("pendingApprovals", "当前账号待审批", count(summary.pendingApprovals())),
                new Metric("activeDisputes", "服务争议", count(summary.activeDisputes())),
                new Metric("pausedAgents", "暂停范围数量",
                        summary.pausedAgents() == null ? null : count(summary.pausedAgents().size())),
                new Metric("arrearsSummary", "欠费账单笔数", arrears == null ? null : count(arrears.count())),
                new Metric("arrearsSummary", "欠费金额（元）", arrears == null ? null : money(arrears.amount())))
                .filter(metric -> briefing.applicableMetrics().contains(metric.key()))
                .toList();
    }

    private static String count(Integer value) {
        return value != null && value >= 0 ? value.toString() : null;
    }

    private static String money(String value) {
        return value != null && MONEY.matcher(value).matches() ? value : null;
    }

    private static byte[] encode(List<Metric> metrics, String generatedAt) {
        // 固定指标名和状态，数值已按计数/金额白名单校验。没有自由文本进入 CSV。
        StringBuilder csv = new StringBuilder("\uFEFF\"生成时间（上海时间）\",\"指标\",\"数值\",\"状态\"\r\n");
        for (Metric metric : metrics) {
            csv.append('"').append(generatedAt).append("\",\"").append(metric.label()).append("\",\"")
                    .append(metric.value() == null ? "" : metric.value()).append("\",\"")
                    .append(metric.value() == null ? "不可用" : "可用").append("\"\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void appendAudit(TenantContext context, Instant generatedAt, UUID requestId, String result,
                             int rowCount, long unavailableCount) {
        UUID eventId = UUID.randomUUID();
        var event = new OperationsEvent(eventId, context.tenantId(), context.communityId(), generatedAt,
                AuditEventService.DOMAIN_OPERATIONS, AuditEventService.ACTOR_STAFF, context.operatorId(), null,
                null, "DASHBOARD_BRIEFING_EXPORTED", null, "dashboard_briefing_export", eventId,
                null, null, result, null, requestId.toString(),
                Map.of("rowCount", rowCount, "unavailableCount", unavailableCount));
        try {
            auditEventService.appendIsolated(event);
        } catch (RuntimeException exception) {
            log.warn("dashboard_briefing_export_audit_failed requestId={} errorType={}",
                    requestId, exception.getClass().getSimpleName());
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                    "导出审计写入失败，未生成文件");
        }
    }

    private record Metric(String key, String label, String value) {}

    public record ExportFile(byte[] csv, String filename) {}
}
