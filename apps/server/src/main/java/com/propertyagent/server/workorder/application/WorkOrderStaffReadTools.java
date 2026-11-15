package com.propertyagent.server.workorder.application;

import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class WorkOrderStaffReadTools implements StaffReadToolSource {
    private static final List<Tool> TOOLS = List.of(
            new Tool("work_orders", "按关键词、状态、楼栋或风险级别查询报修工单", SERVICE_STAFF,
                    Map.of("status", "工单状态 PENDING_INFO/PENDING_ASSIGNMENT/PENDING_ACCEPTANCE/IN_PROGRESS/PENDING_INSPECTION/CLOSED/CANCELLED/REJECTED",
                            "riskLevel", "工单风险级别 NORMAL/EMERGENCY/L3_RISK",
                            "buildingId", "楼栋 UUID", "unitId", "房屋 UUID", "keyword", "工单号或房屋关键词")),
            new Tool("work_order_detail", "查询单个报修工单、指派、验收和时间线", SERVICE_STAFF,
                    Map.of("workOrderId", "必填，工单 UUID")),
            new Tool("work_order_statistics", "查询工单新增趋势与超时统计", SERVICE_STAFF, Map.of())
    );
    private static final String DETAIL = "admin-workorder-detail";

    private final WorkOrderApplicationService workOrders;

    WorkOrderStaffReadTools(WorkOrderApplicationService workOrders) {
        this.workOrders = workOrders;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        return switch (tool) {
            case "work_orders" -> List.of(list(filters, page));
            case "work_order_detail" -> detail(filters);
            case "work_order_statistics" -> statistics();
            default -> throw new IllegalArgumentException("Unknown work order query");
        };
    }

    private Section list(Map<String, Object> filters, int page) {
        var result = workOrders.listWorkOrders(string(filters, "status"), string(filters, "riskLevel"),
                uuid(filters, "buildingId", false), string(filters, "keyword"), uuid(filters, "unitId", false),
                offset(page), LIMIT);
        return page("报修工单", DETAIL, columns("no", "工单号", "unit", "房屋", "category", "类型", "status", "状态",
                        "risk", "风险级别", "due", "预计完成时间"),
                result.items().stream().map(item -> row(item.id(), "no", item.no(), "unit", item.unitName(),
                        "category", item.category(), "status", item.status(), "risk", item.riskLevel(),
                        "due", item.expectedCompletionAt())).toList(), result.total(), page);
    }

    private List<Section> detail(Map<String, Object> filters) {
        var item = workOrders.getWorkOrder(uuid(filters, "workOrderId", true));
        var info = table("报修工单详情", DETAIL, columns("no", "工单号", "unit", "房屋", "category", "类型", "status", "状态",
                        "risk", "风险级别", "repairer", "当前维修人员", "due", "预计完成时间", "cancel", "申请取消"),
                List.of(row(item.id(), "no", item.no(), "unit", item.unitName(), "category", item.category(),
                        "status", item.status(), "risk", item.riskLevel(), "repairer", item.assignedRepairerName(),
                        "due", item.expectedCompletionAt(), "cancel", item.cancelRequested())));
        var events = table("工单状态变更（前 10 条）", DETAIL,
                columns("at", "时间", "action", "操作", "from", "原状态", "to", "新状态"),
                item.timeline().stream().limit(LIMIT).map(event -> row(null, "at", event.at(),
                        "action", event.action(), "from", event.fromState(), "to", event.toState())).toList());
        return List.of(info, events);
    }

    private List<Section> statistics() {
        var stats = workOrders.getWorkOrderStatistics();
        var sla = stats.slaSnapshot();
        return List.of(table("工单时效", "admin-workorders", columns("asOf", "统计时间", "overdue", "逾期数",
                        "incomplete", "时效信息不全数"), List.of(row(null, "asOf", sla.asOf(),
                        "overdue", sla.overdueCount(), "incomplete", sla.incompleteTimeFactCount()))),
                table("工单新增趋势", "admin-workorders", columns("date", "日期", "count", "新增工单"),
                        stats.dailyCreatedTrend().stream().map(item -> row(null, "date", item.date(),
                                "count", item.count())).toList()));
    }
}
