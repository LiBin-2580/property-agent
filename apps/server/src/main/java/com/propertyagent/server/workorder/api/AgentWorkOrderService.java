package com.propertyagent.server.workorder.api;

import java.util.Map;
import java.util.UUID;

/**
 * Agent 工单操作服务（@NamedInterface，供 agentbridge 工具端点调用）。
 *
 * <p>分类与自动派单的 Agent 专用入口，避免 agentbridge 直接依赖 WorkOrderApplicationService。</p>
 */
public interface AgentWorkOrderService {

    /** Agent 分类工单（classify-work-order 工具）：记录分类结果，不做任何派单操作。 */
    void agentClassifyWorkOrder(UUID agentRunId, UUID workOrderId, String category, String riskLevel,
                                String l3Reason, UUID recommendedRepairerId,
                                String recommendationReason, double confidence, long targetVersion);

    /** Agent 自动派单（auto-assign-work-order 工具）：L1 路径，assignedByType=AGENT。 */
    Map<String, Object> agentAutoAssignWorkOrder(UUID agentRunId, UUID workOrderId, UUID repairerId,
                                                  String reason, long targetVersion);
}
