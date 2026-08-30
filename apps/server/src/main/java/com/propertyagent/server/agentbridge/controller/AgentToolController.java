package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolPipeline;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.AgentScopeConstants;
import com.propertyagent.server.billing.api.BillSummaryQueryService;
import com.propertyagent.server.customerservice.api.AgentMessageService;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.workorder.api.AgentWorkOrderService;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import com.propertyagent.server.workorder.domain.WorkOrderAssignment;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Agent 工具端点（x-internal + serviceAuth，X-Agent-Run-Id 必填）。
 *
 * <p>M4 阶段 4 个工具：query-context/knowledge-search/reply-message/create-work-item；
 * M5 新增维修 Agent 工具：query-work-order-context/classify-work-order/auto-assign-work-order/request-approval。</p>
 */
@RestController
@RequestMapping("/internal/agent-tools")
@Transactional
public class AgentToolController {

    private final AgentRunContextResolver contextResolver;
    private final ToolPipeline toolPipeline;
    private final ConversationContextQueryService conversationContextQueryService;
    private final KnowledgeSearchService knowledgeSearchService;
    private final BillSummaryQueryService billSummaryQueryService;
    private final WorkItemService workItemService;
    private final AgentMessageService agentMessageService;
    private final WorkOrderQueryService workOrderQueryService;
    private final RepairerQueryService repairerQueryService;
    private final AgentWorkOrderService agentWorkOrderService;
    private final WorkOrderApprovalCoordinationPort approvalCoordination;
    private final AgentControlQueryService agentControlQueryService;

    public AgentToolController(AgentRunContextResolver contextResolver,
                               ToolPipeline toolPipeline,
                               ConversationContextQueryService conversationContextQueryService,
                               KnowledgeSearchService knowledgeSearchService,
                               BillSummaryQueryService billSummaryQueryService,
                               WorkItemService workItemService,
                               AgentMessageService agentMessageService,
                               WorkOrderQueryService workOrderQueryService,
                               RepairerQueryService repairerQueryService,
                               AgentWorkOrderService agentWorkOrderService,
                               WorkOrderApprovalCoordinationPort approvalCoordination,
                               AgentControlQueryService agentControlQueryService) {
        this.contextResolver = contextResolver;
        this.toolPipeline = toolPipeline;
        this.conversationContextQueryService = conversationContextQueryService;
        this.knowledgeSearchService = knowledgeSearchService;
        this.billSummaryQueryService = billSummaryQueryService;
        this.workItemService = workItemService;
        this.agentMessageService = agentMessageService;
        this.workOrderQueryService = workOrderQueryService;
        this.repairerQueryService = repairerQueryService;
        this.agentWorkOrderService = agentWorkOrderService;
        this.approvalCoordination = approvalCoordination;
        this.agentControlQueryService = agentControlQueryService;
    }

    /**
     * query-context（L1 只读）：查询对话上下文。
     */
    @PostMapping("/query-context")
    public Map<String, Object> agentQueryContext(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @Valid @RequestBody AgentContextQueryRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "query-context", request, () -> {
            // 查询对话上下文
            ConversationContextQueryService.ConversationContext conversation =
                    conversationContextQueryService.getContext(ctx.tenantId(), request.conversationId());

            if (conversation == null) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
            }

            // 查询账单摘要（按单元）
            List<BillSummaryQueryService.CustomerServiceBillSummary> bills = new ArrayList<>();
            if (conversation.unitId() != null) {
                bills = billSummaryQueryService.listByUnit(ctx.tenantId(), conversation.unitId());
            }

            // 构建响应
            Map<String, Object> response = new HashMap<>();
            response.put("conversation", Map.of(
                    "id", conversation.conversationId(),
                    "status", conversation.status(),
                    "controlState", conversation.controlState()));
            response.put("owner", Map.of(
                    "accountId", conversation.ownerAccountId(),
                    "name", conversation.ownerName() != null ? conversation.ownerName() : ""));
            response.put("bills", bills);
            response.put("workOrders", new ArrayList<>()); // M5 接线
            response.put("disputes", new ArrayList<>());   // M7 接线

            return response;
        });
    }

    /**
     * knowledge-search（L1 只读）：知识库检索。
     */
    @PostMapping("/knowledge-search")
    public Map<String, Object> agentKnowledgeSearch(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @Valid @RequestBody KnowledgeSearchRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "knowledge-search", request, () -> {
            List<KnowledgeSearchService.KnowledgeSearchResult> results =
                    knowledgeSearchService.searchPublished(ctx.tenantId(), request.query(), request.limit());

            List<Map<String, Object>> items = results.stream()
                    .map(r -> {
                        Map<String, Object> item = new HashMap<>();
                        item.put("articleId", r.articleId());
                        item.put("title", r.title());
                        item.put("snippet", r.snippet());
                        item.put("category", r.category());
                        return item;
                    })
                    .toList();

            Map<String, Object> response = new HashMap<>();
            response.put("items", items);
            return response;
        });
    }

    /**
     * reply-message（L1 写）：自动回答/追问（P006-M4-4b 前置，方案 A′）。
     */
    @PostMapping("/reply-message")
    public Map<String, Object> agentReplyMessage(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody AgentReplyRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "reply-message", request, idempotencyKey, request.conversationId(), () -> {
            // 组装来源引用
            List<AgentMessageService.AgentReplySource> sources = null;
            if (request.sources() != null) {
                sources = request.sources().stream()
                        .map(s -> new AgentMessageService.AgentReplySource(
                                s.get("reference"), s.get("title"), s.get("snippet")))
                        .toList();
            }

            // 调用消息写入服务（幂等 + 消息写入 + 状态更新在同一事务）
            UUID messageId = agentMessageService.sendAgentReply(
                    ctx.tenantId(),
                    request.conversationId(),
                    request.content(),
                    request.kind(),
                    request.followUpQuestions(),
                    sources,
                    idempotencyKey);

            // 构建 ToolResult
            Map<String, Object> toolResult = new HashMap<>();
            toolResult.put("outcome", "EXECUTED");
            toolResult.put("result", Map.of("messageId", messageId.toString()));
            return toolResult;
        });
    }

    /**
     * create-work-item（L3）：创建人工任务。
     */
    @PostMapping("/create-work-item")
    public Map<String, Object> agentCreateWorkItem(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody AgentCreateWorkItemRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "create-work-item", request, idempotencyKey, null, () -> {
            UUID workItemId = workItemService.createWorkItem(
                    ctx.tenantId(), ctx.communityId(), request.type(),
                    request.objectId(), request.summary(), null);

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "WORK_ITEM_CREATED");
            result.put("workItemId", workItemId);
            return result;
        });
    }

    // ==================== M5 维修 Agent 工具 ====================

    /**
     * query-work-order-context（L1 只读）：查询工单上下文（不含账单，AC-004）。
     */
    @PostMapping("/query-work-order-context")
    @SuppressWarnings("unchecked")
    public Map<String, Object> agentQueryWorkOrderContext(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @Valid @RequestBody WorkOrderContextQueryRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "query-work-order-context", request, () -> {
            WorkOrderQueryService.WorkOrderBrief brief = workOrderQueryService
                    .findBrief(ctx.tenantId(), ctx.communityId(), request.workOrderId())
                    .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "工单不存在"));

            // 有效维修人员候选
            List<RepairerQueryService.RepairerCandidate> candidates =
                    repairerQueryService.listActiveRepairers(ctx.tenantId(), ctx.communityId());
            List<Map<String, Object>> validCandidates = candidates.stream()
                    .map(c -> Map.<String, Object>of("id", c.id().toString(), "name", c.name()))
                    .toList();

            // 历史拒单维修人员 ID
            List<WorkOrderQueryService.AssignmentRecord> assignments = workOrderQueryService
                    .listAssignments(ctx.tenantId(), request.workOrderId());
            List<String> rejectedIds = assignments.stream()
                    .filter(a -> WorkOrderAssignment.STATUS_REJECTED.equals(a.status()))
                    .map(a -> a.repairerId().toString())
                    .distinct()
                    .toList();

            // 组装响应（不含任何账单字段）
            Map<String, Object> workOrder = new HashMap<>();
            workOrder.put("id", brief.workOrderId().toString());
            workOrder.put("no", brief.no());
            workOrder.put("unitId", brief.unitId() != null ? brief.unitId().toString() : null);
            workOrder.put("unitName", brief.unitName());
            workOrder.put("description", brief.description());
            workOrder.put("contactPhone", brief.contactPhone());
            workOrder.put("status", brief.status());
            workOrder.put("riskLevel", brief.riskLevel());
            workOrder.put("category", brief.category());
            workOrder.put("version", brief.version());
            workOrder.put("assignedRepairerId", brief.assignedRepairerId() != null ? brief.assignedRepairerId().toString() : null);
            workOrder.put("expectedCompletionAt", brief.expectedCompletionAt() != null ? brief.expectedCompletionAt().toString() : null);

            Map<String, Object> response = new HashMap<>();
            response.put("workOrder", workOrder);
            response.put("validCandidates", validCandidates);
            response.put("rejectedRepairerIds", rejectedIds);
            return response;
        });
    }

    /**
     * classify-work-order（L1 写）：Agent 分类工单（分类与派单必须拆开）。
     */
    @PostMapping("/classify-work-order")
    public Map<String, Object> agentClassifyWorkOrder(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody AgentClassifyWorkOrderRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        // AGENT 范围暂停检查（与 auto-assign/request-approval 一致，在 toolPipeline.run 之前）
        UUID agentScopeId = AgentScopeConstants.resolve(ctx.agentType());
        if (agentScopeId != null && agentControlQueryService.isPaused(ScopeType.AGENT, agentScopeId)) {
            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "NEEDS_HUMAN");
            result.put("error", Map.of("code", "AGENT_PAUSED", "message", "Agent 已暂停，分类操作被拒绝"));
            return result;
        }

        return (Map<String, Object>) toolPipeline.run(ctx, "classify-work-order", request,
                idempotencyKey, null, () -> {
            agentWorkOrderService.agentClassifyWorkOrder(
                    ctx.agentRunId(), request.workOrderId(), request.category(),
                    request.riskLevel(), request.l3Reason(), request.recommendedRepairerId(),
                    request.recommendationReason(), request.confidence(), request.targetVersion());

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "EXECUTED");
            result.put("workOrderId", request.workOrderId().toString());
            return result;
        });
    }

    /**
     * auto-assign-work-order（L1 写）：Agent 自动派单（FR-WO-005 全条件满足时）。
     */
    @PostMapping("/auto-assign-work-order")
    public Map<String, Object> agentAutoAssign(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody AgentAutoAssignRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        // AGENT 范围暂停检查（FR-WO-005 条件五，假设 6）
        UUID agentScopeId = AgentScopeConstants.resolve(ctx.agentType());
        if (agentScopeId != null && agentControlQueryService.isPaused(ScopeType.AGENT, agentScopeId)) {
            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "NEEDS_HUMAN");
            result.put("error", Map.of("code", "AGENT_PAUSED", "message", "Agent 已暂停，自动派单被拒绝"));
            return result;
        }

        return (Map<String, Object>) toolPipeline.run(ctx, "auto-assign-work-order", request,
                idempotencyKey, null, () -> {
            return agentWorkOrderService.agentAutoAssignWorkOrder(
                    ctx.agentRunId(), request.workOrderId(), request.repairerId(),
                    request.reason(), request.targetVersion());
        });
    }

    /**
     * request-approval（L2 写）：Agent 创建审批请求（EMERGENCY/冲突/无人可派/低置信度）。
     *
     * <p>改走 workorder 公共命令端口，在 agentWorkOrderService 中验证
     * targetType、工单存在性、Tenant、状态、版本一致性。</p>
     */
    @PostMapping("/request-approval")
    @SuppressWarnings("unchecked")
    public Map<String, Object> agentRequestApproval(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody AgentRequestApprovalRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        // M5 白名单：仅 WORK_ORDER_ASSIGNMENT
        if (!"WORK_ORDER_ASSIGNMENT".equals(request.actionType())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "M5 仅支持 WORK_ORDER_ASSIGNMENT 审批类型");
        }
        // targetType 校验
        if (!"workOrder".equals(request.targetType())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "M5 request-approval 仅支持 targetType=workOrder");
        }

        // AGENT 范围暂停检查（移至 toolPipeline.run() 之前，避免暂停结果被幂等层缓存）
        UUID agentScopeId = AgentScopeConstants.resolve(ctx.agentType());
        if (agentScopeId != null && agentControlQueryService.isPaused(ScopeType.AGENT, agentScopeId)) {
            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "NEEDS_HUMAN");
            result.put("error", Map.of("code", "AGENT_PAUSED", "message", "Agent 已暂停，审批请求被拒绝"));
            return result;
        }

        return (Map<String, Object>) toolPipeline.run(ctx, "request-approval", request,
                idempotencyKey, null, () -> {
            // 走 workorder 公共命令端口，内部验证工单存在性、Tenant、状态、版本
            UUID approvalRequestId = agentWorkOrderService.requestApprovalForWorkOrder(
                    ctx.agentRunId(), request.targetId(), request.reason(),
                    request.expectedSideEffects(), request.previousRequestId(),
                    Long.parseLong(request.targetVersion()));

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "PENDING_APPROVAL");
            result.put("approvalRequestId", approvalRequestId.toString());
            return result;
        });
    }

    // ==================== 请求 DTO ====================

    public record AgentContextQueryRequest(
            @NotNull UUID conversationId
    ) {
    }

    public record KnowledgeSearchRequest(
            @NotBlank @Size(max = 200) String query,
            @Min(1) @Max(10) int limit
    ) {
    }

    public record AgentReplyRequest(
            @NotNull UUID conversationId,
            @NotBlank @Size(max = 4000) String content,
            @NotBlank String kind, // ANSWER/CLARIFY
            List<String> followUpQuestions,
            List<Map<String, String>> sources
    ) {
    }

    public record AgentCreateWorkItemRequest(
            @NotBlank String type, // WorkItemType 枚举
            UUID objectId,
            @NotBlank @Size(max = 2000) String summary,
            List<UUID> attachmentIds
    ) {
    }

    // ── M5 维修 Agent 请求 DTO ──

    public record WorkOrderContextQueryRequest(
            @NotNull UUID workOrderId
    ) {
    }

    public record AgentClassifyWorkOrderRequest(
            @NotNull UUID workOrderId,
            @NotBlank @Size(max = 64) String category,
            @NotBlank String riskLevel,   // NORMAL / EMERGENCY / L3_RISK
            @Size(max = 500) String l3Reason,
            UUID recommendedRepairerId,
            @Size(max = 500) String recommendationReason,
            double confidence,
            @NotNull Long targetVersion
    ) {
    }

    public record AgentAutoAssignRequest(
            @NotNull UUID workOrderId,
            @NotNull UUID repairerId,
            @NotBlank @Size(max = 500) String reason,
            @NotNull Long targetVersion
    ) {
    }

    public record AgentRequestApprovalRequest(
            @NotBlank String actionType,   // M5 白名单: WORK_ORDER_ASSIGNMENT
            @NotBlank String targetType,
            @NotNull UUID targetId,
            @NotBlank @Size(max = 1000) String reason,
            @Size(max = 1000) String expectedSideEffects,
            UUID previousRequestId,
            @NotBlank String targetVersion,
            Map<String, Object> payload
    ) {
    }
}
