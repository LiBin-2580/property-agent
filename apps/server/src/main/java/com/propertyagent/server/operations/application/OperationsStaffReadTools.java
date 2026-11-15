package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.dto.AuditEventResponse;
import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class OperationsStaffReadTools implements StaffReadToolSource {
    private static final String AUDIT = "admin-audit-events";
    private static final List<Tool> TOOLS = List.of(
            new Tool("dashboard_summary", "查看当前角色可见的运营看板指标和不可用状态", ALL_STAFF, Map.of()),
            new Tool("my_work_items", "分页查看当前员工按角色可见的工作台待办", ALL_STAFF,
                    Map.of("status", "待办状态 PENDING/IN_PROGRESS/DONE/CANCELLED")),
            new Tool("task_detail", "查询已知任务编号的当前状态", ALL_STAFF, Map.of("taskId", "必填，任务 UUID")),
            new Tool("failed_tasks", "查询失败任务与可重试状态", ADMIN_STAFF, Map.of("retryable", "可重试，true/false")),
            new Tool("audit_events", "查看授权范围内的审计事件或指定事件详情", ALL_STAFF,
                    Map.of("businessDomain", "业务域代码", "action", "操作代码", "result", "结果代码",
                            "objectId", "关联对象 UUID", "eventId", "可选，指定审计事件的 UUID")),
            new Tool("audit_statistics", "查看审计事件月度统计", List.of("ROLE-001"), Map.of())
    );

    private final DashboardQueryService dashboard;
    private final WorkItemQueryService workItems;
    private final TaskQueryService tasks;
    private final FailedTaskQueryService failedTasks;
    private final AuditEventQueryService audits;

    OperationsStaffReadTools(DashboardQueryService dashboard, WorkItemQueryService workItems,
                             TaskQueryService tasks, FailedTaskQueryService failedTasks, AuditEventQueryService audits) {
        this.dashboard = dashboard;
        this.workItems = workItems;
        this.tasks = tasks;
        this.failedTasks = failedTasks;
        this.audits = audits;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        return switch (tool) {
            case "dashboard_summary" -> dashboard();
            case "my_work_items" -> List.of(workItems(filters, page));
            case "task_detail" -> List.of(taskDetail(filters));
            case "failed_tasks" -> List.of(failedTasks(filters, page));
            case "audit_events" -> List.of(auditEvents(filters, page));
            case "audit_statistics" -> List.of(auditStatistics());
            default -> throw new IllegalArgumentException("Unknown operations query");
        };
    }

    private List<Section> dashboard() {
        var result = dashboard.getSummary();
        var sections = new ArrayList<Section>();
        var rows = new ArrayList<Row>();
        addMetric(rows, "待办", result.pendingWorkItems());
        addMetric(rows, "逾期工单", result.overdueWorkOrders());
        addMetric(rows, "待审批", result.pendingApprovals());
        addMetric(rows, "进行中争议", result.activeDisputes());
        if (result.pausedAgents() != null) addMetric(rows, "暂停 Agent 数", result.pausedAgents().size());
        if (result.arrearsSummary() != null) {
            addMetric(rows, "欠费账单数", result.arrearsSummary().count());
            addMetric(rows, "欠费金额", result.arrearsSummary().amount());
        }
        sections.add(table("运营看板", "admin-home", columns("metric", "指标", "value", "值"), rows));
        if (!result.unavailableMetrics().isEmpty()) {
            sections.add(table("当前无法获取的指标", "admin-home", columns("metric", "指标", "code", "原因代码"),
                    result.unavailableMetrics().stream().map(item -> row(null, "metric", item.metric(),
                            "code", item.code())).toList()));
        }
        return sections;
    }

    private static void addMetric(List<Row> rows, String label, Object value) {
        if (value != null) rows.add(row(null, "metric", label, "value", value));
    }

    private Section workItems(Map<String, Object> filters, int page) {
        var result = workItems.listMyWorkItems(string(filters, "status"), offset(page), LIMIT);
        return page("工作台待办", "admin-home", columns("type", "类型", "status", "状态", "domain", "业务域", "due", "到期时间"),
                result.items().stream().map(item -> row(null, "type", item.type(), "status", item.status(),
                        "domain", item.businessDomain(), "due", item.dueAt())).toList(), result.total(), page);
    }

    private Section taskDetail(Map<String, Object> filters) {
        var item = tasks.getTask(uuid(filters, "taskId", true));
        return table("任务详情", null, columns("type", "类型", "status", "状态", "domain", "业务域", "attempts", "执行次数",
                        "created", "创建时间", "finished", "完成时间"), List.of(row(item.id(), "type", item.type(),
                        "status", item.status(), "domain", item.businessDomain(), "attempts", item.attempts(),
                        "created", item.createdAt(), "finished", item.finishedAt())));
    }

    private Section failedTasks(Map<String, Object> filters, int page) {
        var result = failedTasks.list(flag(filters, "retryable"), offset(page), LIMIT);
        return page("失败任务", "admin-agent-controls", columns("type", "类型", "domain", "业务域", "status", "状态",
                        "error", "错误码", "retryable", "可重试", "created", "创建时间"), result.items().stream().map(item ->
                        row(item.id(), "type", item.taskType(), "domain", item.businessDomain(), "status", item.status(),
                                "error", item.lastErrorCode(), "retryable", item.retryable(), "created", item.createdAt())).toList(),
                result.total(), page);
    }

    private Section auditEvents(Map<String, Object> filters, int page) {
        var eventId = uuid(filters, "eventId", false);
        var columns = columns("at", "时间", "domain", "业务域", "action", "动作", "result", "结果", "risk", "风险等级");
        if (eventId != null) {
            return table("审计事件详情", AUDIT, columns, List.of(auditRow(audits.getEvent(eventId))));
        }
        var result = audits.list(string(filters, "businessDomain"), null, null, string(filters, "action"),
                null, uuid(filters, "objectId", false), string(filters, "result"), null, null, null, null,
                offset(page), LIMIT);
        return page("审计事件", AUDIT, columns,
                result.items().stream().map(OperationsStaffReadTools::auditRow).toList(), result.total(), page);
    }

    private static Row auditRow(AuditEventResponse event) {
        return row(event.id(), "at", event.occurredAt(), "domain", event.businessDomain(), "action", event.action(),
                "result", event.result(), "risk", event.riskLevel());
    }

    private Section auditStatistics() {
        var result = audits.getStatistics();
        return table("审计月度统计", AUDIT, columns("month", "月份", "count", "事件数"),
                result.monthlyEventCounts().stream().map(item -> row(null, "month", item.month(),
                        "count", item.eventCount())).toList());
    }
}
