package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.shared.StaffReadToolSource;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class CollectionStaffReadTools implements StaffReadToolSource {
    private static final String COLLECTION = "admin-collection";
    private static final List<Tool> TOOLS = List.of(
            new Tool("collection_tasks", "搜索催缴任务及当前状态", FINANCE_STAFF,
                    Map.of("status", "催缴任务状态 ACTIVE/PAUSED/COMPLETED/CANCELLED，默认 ACTIVE",
                            "unitId", "房屋 UUID", "keyword", "账单号或房屋关键词",
                            "createdFrom", "创建日期起点 YYYY-MM-DD", "createdTo", "创建日期终点 YYYY-MM-DD")),
            new Tool("collection_task_detail", "查看单个催缴任务、承诺和争议状态", FINANCE_STAFF,
                    Map.of("taskId", "必填，催缴任务 UUID")),
            new Tool("collection_tasks_for_bill", "按已知账单 UUID 查询关联催缴任务", FINANCE_STAFF,
                    Map.of("billId", "必填，账单 UUID")),
            new Tool("collection_reminders", "分页查询单个催缴任务的提醒记录", FINANCE_STAFF,
                    Map.of("taskId", "必填，催缴任务 UUID", "status", "提醒状态 PENDING/SENDING/SENT/SKIPPED/FAILED/RETRY/DRAFT_LETTER",
                            "createdFrom", "创建日期起点 YYYY-MM-DD", "createdTo", "创建日期终点 YYYY-MM-DD")),
            new Tool("payment_promises", "查询缴费承诺和承诺日期", FINANCE_STAFF,
                    Map.of("status", "缴费承诺状态 RECORDED/DUE/FULFILLED/BROKEN/CANCELLED，默认 RECORDED")),
            new Tool("service_disputes", "查询服务争议列表或指定争议详情", FINANCE_STAFF,
                    Map.of("status", "服务争议状态 OPEN/SERVICE_RESOLVED/RECOVERY_PENDING/CLOSED",
                            "disputeId", "可选，查看指定争议的 UUID"))
    );

    private final CollectionTaskService tasks;
    private final PaymentPromiseApplicationService promises;
    private final ServiceDisputeApplicationService disputes;
    private final CollectionTaskRepository taskRepository;

    CollectionStaffReadTools(CollectionTaskService tasks, PaymentPromiseApplicationService promises,
                             ServiceDisputeApplicationService disputes, CollectionTaskRepository taskRepository) {
        this.tasks = tasks;
        this.promises = promises;
        this.disputes = disputes;
        this.taskRepository = taskRepository;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        return switch (tool) {
            case "collection_tasks" -> List.of(taskList(filters, page));
            case "collection_task_detail" -> detail(filters);
            case "collection_tasks_for_bill" -> List.of(tasksForBill(filters, page));
            case "collection_reminders" -> List.of(reminders(filters, page));
            case "payment_promises" -> List.of(promises(filters, page));
            case "service_disputes" -> List.of(disputes(filters, page));
            default -> throw new IllegalArgumentException("Unknown collection query");
        };
    }

    private Section tasksForBill(Map<String, Object> filters, int page) {
        var context = TenantContext.current();
        var billId = uuid(filters, "billId", true);
        var rows = taskRepository.findByBillId(context.tenantId(), billId).stream()
                .filter(item -> context.communityId().equals(item.getCommunityId()))
                .sorted(Comparator.comparing(CollectionTask::getCreatedAt).reversed().thenComparing(CollectionTask::getId))
                .map(item -> row(item.getId(), "status", item.getStatus(), "stage", item.getCurrentStage(),
                        "next", item.getNextActionAt(), "created", item.getCreatedAt())).toList();
        return paginate("关联催缴任务", COLLECTION, columns("status", "状态", "stage", "阶段", "next", "下次跟进",
                "created", "创建时间"), rows, page);
    }

    private Section taskList(Map<String, Object> filters, int page) {
        var result = tasks.list(string(filters, "status"), uuid(filters, "unitId", false),
                date(filters, "createdFrom"), date(filters, "createdTo"), string(filters, "keyword"), offset(page), LIMIT);
        return page("催缴任务", COLLECTION, columns("bill", "账单", "unit", "房屋", "status", "状态",
                        "next", "下次跟进"), result.items().stream().map(item -> row(item.id(), "bill", item.billNo(),
                        "unit", item.unitName(), "status", item.status(), "next", item.nextActionAt())).toList(),
                result.total(), page);
    }

    private List<Section> detail(Map<String, Object> filters) {
        var item = tasks.getDetail(uuid(filters, "taskId", true));
        var task = table("催缴任务详情", COLLECTION, columns("status", "状态", "stage", "阶段", "next", "下次跟进",
                        "source", "来源", "created", "创建时间"),
                List.of(row(item.id(), "status", item.status(), "stage", item.currentStage(), "next", item.nextActionAt(),
                        "source", item.source(), "created", item.createdAt())));
        var promiseList = table("关联缴费承诺", COLLECTION, columns("date", "承诺日期", "amount", "金额", "status", "状态"),
                item.promises().stream().limit(LIMIT).map(promise -> row(null, "date", promise.promisedDate(),
                        "amount", promise.amount(), "status", promise.status())).toList());
        var disputeList = table("关联服务争议", COLLECTION, columns("status", "状态", "created", "创建时间"),
                item.disputes().stream().limit(LIMIT).map(dispute -> row(null, "status", dispute.status(),
                        "created", dispute.createdAt())).toList());
        return List.of(task, promiseList, disputeList);
    }

    private Section reminders(Map<String, Object> filters, int page) {
        var taskId = uuid(filters, "taskId", true);
        var result = tasks.queryReminders(taskId, string(filters, "status"), date(filters, "createdFrom"),
                date(filters, "createdTo"), offset(page), LIMIT);
        return page("催缴提醒记录", COLLECTION, columns("stage", "阶段", "status", "状态", "channel", "渠道",
                        "delivery", "送达状态", "sent", "发送时间"), result.items().stream().map(item -> row(null,
                        "stage", item.stage(), "status", item.status(), "channel", item.channel(),
                        "delivery", item.deliveryStatus(), "sent", item.sentAt())).toList(), result.total(), page);
    }

    private Section promises(Map<String, Object> filters, int page) {
        var result = promises.listPromises(TenantContext.current().tenantId(), string(filters, "status"),
                offset(page), LIMIT);
        return page("缴费承诺", COLLECTION, columns("bill", "账单 ID", "date", "承诺日期", "amount", "金额",
                        "status", "状态"), result.items().stream().map(item -> row(null, "bill", item.billId().toString(),
                        "date", item.promisedDate(), "amount", item.amount(), "status", item.status())).toList(),
                result.total(), page);
    }

    private Section disputes(Map<String, Object> filters, int page) {
        var tenantId = TenantContext.current().tenantId();
        var id = uuid(filters, "disputeId", false);
        var columns = columns("unit", "房屋", "status", "状态", "paused", "暂停时间", "created", "创建时间");
        if (id != null) {
            return table("服务争议详情", COLLECTION, columns, List.of(disputeRow(disputes.getDispute(tenantId, id))));
        }
        var result = disputes.listDisputes(tenantId, string(filters, "status"), offset(page), LIMIT);
        return page("服务争议", COLLECTION, columns,
                result.items().stream().map(CollectionStaffReadTools::disputeRow).toList(), result.total(), page);
    }

    private static Row disputeRow(CollectionDtos.ServiceDisputeResponse item) {
        return row(null, "unit", item.unitName(), "status", item.status(), "paused", item.pausedAt(),
                "created", item.createdAt());
    }
}
