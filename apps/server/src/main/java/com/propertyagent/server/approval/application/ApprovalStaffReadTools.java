package com.propertyagent.server.approval.application;

import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.shared.StaffReadToolSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.propertyagent.server.shared.StaffReadViews.*;

@Component
class ApprovalStaffReadTools implements StaffReadToolSource {
    private static final List<Tool> TOOLS = List.of(
            new Tool("approval_requests", "查询审批队列或指定审批详情", ADMIN_STAFF,
                    Map.of("status", "审批状态代码", "scope", "pending 只看待审批，mine 只看可审批或本人发起，all 查看可见的全部",
                            "requestId", "可选，审批单 UUID"))
    );

    private final ApprovalRequestApplicationService approvals;

    ApprovalStaffReadTools(ApprovalRequestApplicationService approvals) {
        this.approvals = approvals;
    }

    @Override
    public List<Tool> tools() {
        return TOOLS;
    }

    @Override
    public List<Section> execute(String tool, Map<String, Object> filters, int page) {
        authorize(TOOLS, tool);
        var id = uuid(filters, "requestId", false);
        var columns = columns("action", "审批动作", "target", "对象类型", "status", "状态", "risk", "风险级别",
                "expires", "到期时间");
        if (id != null) {
            return List.of(table("审批详情", "admin-approvals", columns, List.of(approvalRow(approvals.get(id)))));
        }
        String scope = string(filters, "scope");
        if (scope != null && !List.of("pending", "mine", "all").contains(scope)) {
            throw new IllegalArgumentException("Invalid approval scope");
        }
        var result = approvals.list(string(filters, "status"), scope, offset(page), LIMIT);
        return List.of(page("审批队列", "admin-approvals", columns,
                result.items().stream().map(ApprovalStaffReadTools::approvalRow).toList(), result.total(), page));
    }

    private static Row approvalRow(ApprovalDtos.ApprovalRequestResponse item) {
        return row(item.id(), "action", item.actionType(), "target", item.targetType(), "status", item.status(),
                "risk", item.riskLevel(), "expires", item.expiresAt());
    }
}
