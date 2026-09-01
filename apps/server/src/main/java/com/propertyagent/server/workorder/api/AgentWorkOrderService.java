package com.propertyagent.server.workorder.api;

import java.util.Map;
import java.util.UUID;

/**
 * Agent 工单操作服务（@NamedInterface，供 agentbridge 工具端点调用）。
 *
 * <p>分类与自动派单的 Agent 专用入口，避免 agentbridge 直接依赖 WorkOrderApplicationService。</p>
 */
public interface AgentWorkOrderService {

    /**
     * Agent 创建工单（create-work-order 工具）：L1 路径，由客服 Agent 调用。
     *
     * <p>复用 WorkOrderApplicationService.createWorkOrder()，设置 createdByType=AGENT。</p>
     */
    UUID agentCreateWorkOrder(UUID agentRunId, UUID unitId, String description,
                               String contactPhone, String category, UUID conversationId,
                               UUID messageId, String idempotencyKey);

    /** Agent 分类工单（classify-work-order 工具）：记录分类结果，不做任何派单操作。 */
    void agentClassifyWorkOrder(UUID agentRunId, UUID workOrderId, String category, String riskLevel,
                                String l3Reason, UUID recommendedRepairerId,
                                String recommendationReason, double confidence, long targetVersion);

    /** Agent 自动派单（auto-assign-work-order 工具）：L1 路径，assignedByType=AGENT。 */
    Map<String, Object> agentAutoAssignWorkOrder(UUID agentRunId, UUID workOrderId, UUID repairerId,
                                                  String reason, long targetVersion);

    /**
     * Agent 创建审批请求（request-approval 工具）：验证工单状态后走审批协调端口。
     *
     * <p>验证条件：targetType=workOrder、工单存在且属于当前 Tenant、
     * 工单仍为 PENDING_ASSIGNMENT、targetVersion 与真实版本一致。</p>
     */
    UUID requestApprovalForWorkOrder(UUID agentRunId, UUID workOrderId, String reason,
                                      String expectedSideEffects, UUID previousRequestId,
                                      long targetVersion);
}
