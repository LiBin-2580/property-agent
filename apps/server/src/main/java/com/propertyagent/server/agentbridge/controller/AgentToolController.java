package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.AgentRunHandoffService;
import com.propertyagent.server.agentbridge.application.AuditTarget;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolPipeline;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.billing.api.BillSummaryQueryService;
import com.propertyagent.server.collection.api.CollectionAgentToolService;
import com.propertyagent.server.customerservice.api.AgentMessageService;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.customerservice.api.ConversationProcessingStateUpdater;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.AgentWorkOrderService;
import com.propertyagent.server.workorder.api.RepairDispatchEligibility;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import com.propertyagent.server.workorder.api.WorkOrderAssignmentPayload;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import com.propertyagent.server.workorder.api.WorkOrderRepairImageQuery;
import com.propertyagent.server.workorder.domain.WorkOrderAssignment;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Agent 工具端点（x-internal + serviceAuth，X-Agent-Run-Id 必填）。
 *
 * <p>M4 阶段 4 个工具：query-context/knowledge-search/reply-message/create-work-item；
 * M5 新增维修 Agent 工具：query-work-order-context/classify-work-order/auto-assign-work-order/request-approval；
 * M7 新增财务追缴 Agent 工具：record-payment-promise/pause-collection-dispute/suggest-collection-recovery/send-reminder。</p>
 */
@RestController
@RequestMapping("/internal/agent-tools")
@Transactional
public class AgentToolController {

    private static final Set<String> CUSTOMER_SERVICE_WORK_ITEM_TYPES =
            Set.of("L3_CASE", "CONVERSATION");

    private final AgentRunContextResolver contextResolver;
    private final AgentRunHandoffService handoffService;
    private final ToolPipeline toolPipeline;
    private final ConversationContextQueryService conversationContextQueryService;
    private final KnowledgeSearchService knowledgeSearchService;
    private final BillSummaryQueryService billSummaryQueryService;
    private final WorkItemService workItemService;
    private final AgentMessageService agentMessageService;
    private final ConversationProcessingStateUpdater conversationStateUpdater;
    private final WorkOrderQueryService workOrderQueryService;
    private final RepairDispatchEligibility repairEligibility;
    private final WorkOrderRepairImageQuery repairImages;
    private final AgentWorkOrderService agentWorkOrderService;
    private final WorkOrderApprovalCoordinationPort approvalCoordination;
    private final CollectionAgentToolService collectionAgentToolService;
    private final ApprovalRequestService approvalRequestService;
    private final tools.jackson.databind.ObjectMapper objectMapper;

    public AgentToolController(AgentRunContextResolver contextResolver,
                               AgentRunHandoffService handoffService,
                               ToolPipeline toolPipeline,
                               ConversationContextQueryService conversationContextQueryService,
                               KnowledgeSearchService knowledgeSearchService,
                               BillSummaryQueryService billSummaryQueryService,
                               WorkItemService workItemService,
                               AgentMessageService agentMessageService,
                               ConversationProcessingStateUpdater conversationStateUpdater,
                               WorkOrderQueryService workOrderQueryService,
                               RepairDispatchEligibility repairEligibility,
                               WorkOrderRepairImageQuery repairImages,
                               AgentWorkOrderService agentWorkOrderService,
                               WorkOrderApprovalCoordinationPort approvalCoordination,
                               CollectionAgentToolService collectionAgentToolService,
                               ApprovalRequestService approvalRequestService,
                               tools.jackson.databind.ObjectMapper objectMapper) {
        this.contextResolver = contextResolver;
        this.handoffService = handoffService;
        this.toolPipeline = toolPipeline;
        this.conversationContextQueryService = conversationContextQueryService;
        this.knowledgeSearchService = knowledgeSearchService;
        this.billSummaryQueryService = billSummaryQueryService;
        this.workItemService = workItemService;
        this.agentMessageService = agentMessageService;
        this.conversationStateUpdater = conversationStateUpdater;
        this.workOrderQueryService = workOrderQueryService;
        this.repairEligibility = repairEligibility;
        this.repairImages = repairImages;
        this.agentWorkOrderService = agentWorkOrderService;
        this.approvalCoordination = approvalCoordination;
        this.collectionAgentToolService = collectionAgentToolService;
        this.approvalRequestService = approvalRequestService;
        this.objectMapper = objectMapper;
    }

    /**
     * query-context（L1 只读）：查询对话上下文。
     */
    @PostMapping("/query-context")
    public Map<String, Object> agentQueryContext(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestBody AgentContextQueryRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "query-context", request,
                auditTargetOrAgentRun(ctx, "conversation", request.conversationId()), () -> {
            // 查询对话上下文
            ConversationContextQueryService.ConversationContext conversation =
                    conversationContextQueryService.getContext(
                            ctx.tenantId(), request.conversationId(), request.currentMessageId());

            if (conversation == null) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
            }

            // 查询账单摘要（按单元）
            List<BillSummaryQueryService.CustomerServiceBillSummary> bills = new ArrayList<>();
            if (conversation.unitId() != null) {
                bills = billSummaryQueryService.listByUnit(ctx.tenantId(), conversation.unitId());
            }

            // 查询催缴上下文（Collection Agent 需要真实 tasks/disputes/promises）
            List<Map<String, Object>> activeTasks = new ArrayList<>();
            List<Map<String, Object>> disputes = new ArrayList<>();
            List<Map<String, Object>> promises = new ArrayList<>();
            if (conversation.unitId() != null) {
                activeTasks = collectionAgentToolService.listActiveTasksByUnit(
                        ctx.tenantId(), conversation.unitId());
                disputes = collectionAgentToolService.listOpenDisputesByUnit(
                        ctx.tenantId(), conversation.unitId());
                promises = collectionAgentToolService.listActivePromisesByUnit(
                        ctx.tenantId(), conversation.unitId());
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
            response.put("unitId", conversation.unitId());
            response.put("bills", bills);
            response.put("activeTasks", activeTasks);
            response.put("disputes", disputes);
            response.put("promises", promises);
            response.put("recentMessages", conversation.recentMessages().stream()
                    .map(message -> Map.of(
                            "id", message.id(),
                            "senderType", message.senderType(),
                            "content", message.content(),
                            "createdAt", message.createdAt()))
                    .toList());

            return response;
        });
    }

    /**
     * knowledge-search（L1 只读）：知识库检索。
     */
    @PostMapping("/knowledge-search")
    public Map<String, Object> agentKnowledgeSearch(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestBody KnowledgeSearchRequest request) {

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
            @RequestBody AgentReplyRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "reply-message", request, idempotencyKey, request.conversationId(),
                auditTargetOrAgentRun(ctx, "conversation", request.conversationId()), () -> {
            // 组装来源引用
            List<AgentMessageService.AgentReplySource> sources = null;
            if (request.sources() != null) {
                sources = request.sources().stream()
                        .map(s -> new AgentMessageService.AgentReplySource(
                                s.get("reference"), s.get("title"), s.get("snippet")))
                        .toList();
            }

            // 调用消息写入服务（幂等 + 消息写入 + 状态更新在同一事务）
            // 消息层幂等键派生自工具层幂等键，避免与 ToolPipeline 的 claim 冲突
            // （M8 链路修复：双层幂等共用同一 key 导致 TASK_IN_PROGRESS）
            String replyIdempotencyKey = "agent-reply:" + idempotencyKey;
            UUID messageId = agentMessageService.sendAgentReply(
                    ctx.tenantId(),
                    request.conversationId(),
                    request.content(),
                    request.kind(),
                    request.followUpQuestions(),
                    sources,
                    replyIdempotencyKey);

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
            @RequestBody AgentCreateWorkItemRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);
        boolean customerServiceEscalation = "CUSTOMER_SERVICE".equals(ctx.agentType());
        UUID conversationId = customerServiceEscalation && request.objectId() != null
                ? request.objectId() : null;

        return (Map<String, Object>) toolPipeline.run(ctx, "create-work-item", request, idempotencyKey,
                conversationId, auditTargetForWorkItem(ctx, request),
                () -> {
                    if (customerServiceEscalation) {
                        validateCustomerServiceWorkItem(request);
                        handoffService.assertConversationSourceBinding(ctx, request.objectId());
                    }
                }, () -> {
            UUID workItemId = workItemService.createWorkItem(
                    ctx.tenantId(), ctx.communityId(), request.type(),
                    request.objectId(), request.summary(), null, null,
                    trustedBusinessDomain(ctx));
            if (customerServiceEscalation) {
                conversationStateUpdater.markWaitingStaff(ctx.tenantId(), request.objectId());
            }

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "WORK_ITEM_CREATED");
            result.put("workItemId", workItemId);
            return result;
        });
    }

    private static void validateCustomerServiceWorkItem(AgentCreateWorkItemRequest request) {
        if (request.objectId() == null) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "客服转人工必须关联源对话");
        }
        if (!CUSTOMER_SERVICE_WORK_ITEM_TYPES.contains(request.type())) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "客服 Agent 不允许创建 WorkItem 类型: " + request.type());
        }
    }

    /** Safely registers an independent COLLECTION Run from the parent CUSTOMER_SERVICE Run. */
    @PostMapping("/handoff-collection")
    public Map<String, Object> agentHandoffCollection(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentCollectionHandoffRequest request) {
        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);
        return (Map<String, Object>) toolPipeline.run(
                ctx, "handoff-collection", request, idempotencyKey, request.conversationId(),
                auditTargetOrAgentRun(ctx, "conversation", request.conversationId()),
                () -> handoffService.assertSourceBinding(
                        ctx, request.conversationId(), request.messageId()), () -> {
                    var child = handoffService.handoffCollection(
                            ctx, request.conversationId(), request.messageId());
                    return Map.of(
                            "agentRunId", child.getAgentRunId().toString(),
                            "agentType", child.getAgentType(),
                            "status", child.getStatus());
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
            @RequestBody WorkOrderContextQueryRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "query-work-order-context", request,
                auditTargetOrAgentRun(ctx, "work_order", request.workOrderId()), () -> {
            WorkOrderQueryService.WorkOrderBrief brief = workOrderQueryService
                    .findBrief(ctx.tenantId(), ctx.communityId(), request.workOrderId())
                    .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "工单不存在"));

            var scope = new TenantContext(ctx.tenantId(), ctx.communityId(), null);
            List<Map<String, Object>> validCandidates = repairEligibility
                    .listAvailable(scope, request.workOrderId()).stream()
                    .map(c -> Map.<String, Object>of(
                            "id", c.accountId().toString(), "primarySkill", c.primarySkill(),
                            "secondarySkills", c.secondarySkills(), "activeOrders", c.activeOrders()))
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
            if (Boolean.TRUE.equals(request.includeRepairImages())) {
                handoffService.assertWorkOrderSourceBinding(ctx, request.workOrderId());
                response.put("repairImages", repairImages.read(
                        ctx.tenantId(), ctx.communityId(), request.workOrderId()));
            }
            return response;
        });
    }

    /**
     * create-work-order（L1 写）：客服 Agent 创建报修工单（FR-WO-001）。
     */
    @PostMapping("/create-work-order")
    public Map<String, Object> agentCreateWorkOrder(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentCreateWorkOrderRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "create-work-order", request,
                idempotencyKey, null, auditTargetOrAgentRun(ctx, "unit", request.unitId()), () -> {
            UUID workOrderId = agentWorkOrderService.agentCreateWorkOrder(
                    ctx.agentRunId(), request.unitId(), request.description(),
                    request.contactPhone(), request.category(), request.conversationId(),
                    request.messageId(), idempotencyKey);

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "EXECUTED");
            result.put("workOrderId", workOrderId.toString());
            return result;
        });
    }

    /**
     * classify-work-order（L1 写）：Agent 分类工单（分类与派单必须拆开）。
     */
    @PostMapping("/classify-work-order")
    public Map<String, Object> agentClassifyWorkOrder(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentClassifyWorkOrderRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.runWithAgentPauseFallback(
                ctx, "classify-work-order", request, idempotencyKey,
                auditTargetOrAgentRun(ctx, "work_order", request.workOrderId()),
                () -> needsHuman("分类操作被拒绝"),
                () -> handoffService.assertWorkOrderSourceBinding(ctx, request.workOrderId()),
                () -> {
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
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentAutoAssignRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.runWithAgentPauseFallback(
                ctx, "auto-assign-work-order", request, idempotencyKey,
                auditTargetOrAgentRun(ctx, "work_order", request.workOrderId()),
                () -> needsHuman("自动派单被拒绝"),
                () -> handoffService.assertWorkOrderSourceBinding(ctx, request.workOrderId()),
                () -> {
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
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentRequestApprovalRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        // 白名单校验：M5 WORK_ORDER_ASSIGNMENT（workOrder）或 M7 COLLECTION_LETTER_SEND（collectionTask）
        boolean isWorkOrderApproval = "WORK_ORDER_ASSIGNMENT".equals(request.actionType())
                && "workOrder".equals(request.targetType());
        boolean isCollectionApproval = "COLLECTION_LETTER_SEND".equals(request.actionType())
                && "collectionTask".equals(request.targetType());

        AuditTarget approvalTarget = isWorkOrderApproval
                ? auditTargetOrAgentRun(ctx, "work_order", request.targetId())
                : isCollectionApproval
                    ? auditTargetOrAgentRun(ctx, "collection_task", request.targetId())
                    : AuditTarget.agentRun(ctx.agentRunId());
        return (Map<String, Object>) toolPipeline.runWithAgentPauseFallback(
                ctx, "request-approval", request, idempotencyKey, approvalTarget,
                () -> needsHuman("审批请求被拒绝"),
                () -> {
                    if (!isWorkOrderApproval && !isCollectionApproval) {
                        throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                                "request-approval 支持 WORK_ORDER_ASSIGNMENT(workOrder)"
                                        + " 或 COLLECTION_LETTER_SEND(collectionTask)");
                    }
                    if (isWorkOrderApproval) handoffService.assertWorkOrderSourceBinding(ctx, request.targetId());
                },
                () -> {
            if (isWorkOrderApproval) {
                // 走 workorder 公共命令端口，内部验证工单存在性、Tenant、状态、版本
                UUID approvalRequestId = agentWorkOrderService.requestApprovalForWorkOrder(
                        ctx.agentRunId(), request.targetId(), request.reason(),
                        request.expectedSideEffects(), request.previousRequestId(),
                        Long.parseLong(request.targetVersion()));

                Map<String, Object> result = new HashMap<>();
                result.put("outcome", "PENDING_APPROVAL");
                result.put("approvalRequestId", approvalRequestId.toString());
                return result;
            } else {
                // M7 COLLECTION_LETTER_SEND：催缴函审批，走 approval API
                // 审批执行器为 CollectionLetterSendExecutor（M7-5）
                String targetSummary = "催缴函发送 collectionTaskId=" + request.targetId();
                String payloadJson;
                try {
                    payloadJson = request.payload() != null
                            ? objectMapper.writeValueAsString(request.payload())
                            : "{}";
                } catch (Exception ex) {
                    throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                            "payload 序列化失败");
                }

                ApprovalRequestService.Created created = approvalRequestService.createCollectionLetterSend(
                        ctx.tenantId(), ctx.communityId(),
                        request.targetId(),
                        Long.parseLong(request.targetVersion()),
                        targetSummary,
                        payloadJson,
                        request.previousRequestId(),
                        ApprovalRequestService.RequesterType.AGENT,
                        ctx.agentRunId(),
                        "Agent-" + ctx.agentType());

                Map<String, Object> result = new HashMap<>();
                result.put("outcome", "PENDING_APPROVAL");
                result.put("approvalRequestId", created.id().toString());
                return result;
            }
        });
    }

    // ==================== M7 财务追缴 Agent 工具 ====================

    /**
     * record-payment-promise（L1 写）：原子记录缴费承诺并写入业主确认消息。
     */
    @PostMapping("/record-payment-promise")
    public Map<String, Object> agentRecordPaymentPromise(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentRecordPaymentPromiseRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        AuditTarget promiseTarget = request.billId() != null
                    ? new AuditTarget("bill", request.billId())
                    : auditTargetOrAgentRun(ctx, "unit", request.unitId());
        return (Map<String, Object>) toolPipeline.run(ctx, "record-payment-promise", request,
                idempotencyKey, request.conversationId(), promiseTarget,
                () -> handoffService.assertSourceBinding(
                        ctx, request.conversationId(), request.messageId()), () -> {
            ConversationContextQueryService.ConversationContext conversation =
                    conversationContextQueryService.getContext(
                            ctx.tenantId(), request.conversationId());
            if (conversation == null) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
            }
            UUID conversationUnitId = conversation.unitId();
            if (conversationUnitId == null) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "缴费承诺来源对话必须关联房屋");
            }
            boolean billBelongsToConversationUnit = billSummaryQueryService
                    .listByUnit(ctx.tenantId(), conversationUnitId).stream()
                    .anyMatch(bill -> request.billId().equals(bill.billId()));
            if (!billBelongsToConversationUnit) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账单不存在");
            }
            if (request.unitId() != null && !conversationUnitId.equals(request.unitId())) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "承诺房屋与来源对话房屋不一致");
            }
            CollectionAgentToolService.PromiseResult promise = collectionAgentToolService.recordPromise(
                    ctx.tenantId(), ctx.communityId(),
                    request.billId(), conversationUnitId, null,
                    request.promisedDate(), request.amount(),
                    request.messageId());

            String amountText = promise.amount() == null
                    ? ""
                    : "，承诺金额 " + promise.amount().stripTrailingZeros().toPlainString() + " 元";
            String confirmation = "已记录您针对账单 " + promise.billNo()
                    + " 的缴费承诺：承诺日期 " + promise.promisedDate()
                    + amountText + "。账单在实际缴费前仍保持未缴或部分缴状态。";
            agentMessageService.sendAgentReply(
                    ctx.tenantId(),
                    request.conversationId(),
                    confirmation,
                    "ANSWER",
                    List.of(),
                    List.of(),
                    "agent-reply:promise-confirmation:" + idempotencyKey);

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "EXECUTED");
            result.put("promiseId", promise.id().toString());
            return result;
        });
    }

    /**
     * pause-collection-dispute（L1 写）：创建服务争议并暂停催缴。
     */
    @PostMapping("/pause-collection-dispute")
    public Map<String, Object> agentPauseCollectionDispute(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentPauseCollectionDisputeRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "pause-collection-dispute", request,
                idempotencyKey, null, auditTargetOrAgentRun(ctx, "unit", request.unitId()), () -> {
            CollectionAgentToolService.DisputeResult dispute = collectionAgentToolService.pauseCollectionDispute(
                    ctx.tenantId(), ctx.communityId(),
                    request.unitId(), null, request.reason(),
                    request.sourceMessageId(), request.relatedWorkOrderId());

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "EXECUTED");
            result.put("disputeId", dispute.id().toString());
            return result;
        });
    }

    /**
     * suggest-collection-recovery（L1 写）：建议恢复催缴。
     */
    @PostMapping("/suggest-collection-recovery")
    public Map<String, Object> agentSuggestCollectionRecovery(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentSuggestCollectionRecoveryRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "suggest-collection-recovery", request,
                idempotencyKey, null,
                auditTargetOrAgentRun(ctx, "service_dispute", request.disputeId()), () -> {
            collectionAgentToolService.suggestRecovery(ctx.tenantId(), request.disputeId(), request.comment());

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "EXECUTED");
            result.put("disputeId", request.disputeId().toString());
            return result;
        });
    }

    /**
     * send-reminder（L1 写）：发送催缴提醒（走催缴状态机，不允许自定义内容）。
     */
    @PostMapping("/send-reminder")
    public Map<String, Object> agentSendReminder(
            @RequestHeader("X-Agent-Run-Id") String agentRunIdHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AgentSendReminderRequest request) {

        ToolContext ctx = contextResolver.resolve(agentRunIdHeader);

        return (Map<String, Object>) toolPipeline.run(ctx, "send-reminder", request,
                idempotencyKey, null,
                auditTargetOrAgentRun(ctx, "collection_task", request.collectionTaskId()), () -> {
            // 走催缴状态机：验证任务/争议/reminder 状态，使用已注册模板
            UUID messageId = collectionAgentToolService.sendReminder(
                    ctx.tenantId(), ctx.communityId(),
                    request.collectionTaskId(), request.scheduledDay());

            Map<String, Object> result = new HashMap<>();
            result.put("outcome", "EXECUTED");
            result.put("messageId", messageId != null ? messageId.toString() : null);
            return result;
        });
    }

    // ==================== 请求 DTO ====================

    public record AgentContextQueryRequest(
            @NotNull UUID conversationId,
            UUID currentMessageId
    ) {
        public AgentContextQueryRequest(UUID conversationId) {
            this(conversationId, null);
        }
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

    private static Map<String, Object> needsHuman(String message) {
        Map<String, Object> result = new HashMap<>();
        result.put("outcome", "NEEDS_HUMAN");
        result.put("error", Map.of("code", "AGENT_PAUSED", "message", "Agent 已暂停，" + message));
        return result;
    }

    private static AuditTarget auditTargetOrAgentRun(
            ToolContext ctx, String objectType, UUID objectId) {
        return objectId == null
                ? AuditTarget.agentRun(ctx.agentRunId())
                : new AuditTarget(objectType, objectId);
    }

    /**
     * 从可信 ToolContext.agentType 映射 audit businessDomain。
     * 客户端不得提供或覆盖此值。
     */
    private static String trustedBusinessDomain(ToolContext ctx) {
        return switch (ctx.agentType()) {
            case "CUSTOMER_SERVICE" -> AuditEventService.DOMAIN_CUSTOMER_SERVICE;
            case "WORK_ORDER" -> AuditEventService.DOMAIN_WORK_ORDER;
            case "COLLECTION" -> AuditEventService.DOMAIN_COLLECTION;
            default -> throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "未知 Agent 类型，无法确定可信业务域: " + ctx.agentType());
        };
    }

    private static AuditTarget auditTargetForWorkItem(
            ToolContext ctx, AgentCreateWorkItemRequest request) {
        if (request.objectId() == null || request.type() == null) {
            return AuditTarget.agentRun(ctx.agentRunId());
        }
        String objectType = switch (request.type()) {
            case "CONVERSATION" -> "conversation";
            case "WORK_ORDER_TIMEOUT" -> "work_order";
            case "L3_CASE" -> switch (ctx.agentType()) {
                case "CUSTOMER_SERVICE" -> "conversation";
                case "WORK_ORDER" -> "work_order";
                default -> "agent_run";
            };
            case "COLLECTION" -> "collection_task";
            case "APPROVAL" -> "approval_request";
            case "FAILED_TASK" -> "failed_task";
            default -> "agent_run";
        };
        return "agent_run".equals(objectType)
                ? AuditTarget.agentRun(ctx.agentRunId())
                : new AuditTarget(objectType, request.objectId());
    }

    public record AgentCreateWorkItemRequest(
            @NotBlank String type, // WorkItemType 枚举
            UUID objectId,
            @NotBlank @Size(max = 2000) String summary,
            List<UUID> attachmentIds
    ) {
    }

    public record AgentCollectionHandoffRequest(
            @NotNull UUID conversationId,
            @NotNull UUID messageId
    ) {
    }

    // ── M5 维修 Agent 请求 DTO ──

    public record WorkOrderContextQueryRequest(
            @NotNull UUID workOrderId,
            Boolean includeRepairImages
    ) {
        public WorkOrderContextQueryRequest(UUID workOrderId) {
            this(workOrderId, false);
        }
    }

    public record AgentCreateWorkOrderRequest(
            @NotNull UUID unitId,
            @NotBlank @Size(max = 2000) String description,
            @NotBlank @Size(max = 20) String contactPhone,
            @Size(max = 64) String category,
            UUID conversationId,
            UUID messageId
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
            @NotBlank String actionType,   // WORK_ORDER_ASSIGNMENT | COLLECTION_LETTER_SEND
            @NotBlank String targetType,
            @NotNull UUID targetId,
            @NotBlank @Size(max = 1000) String reason,
            @Size(max = 1000) String expectedSideEffects,
            UUID previousRequestId,
            @NotBlank String targetVersion,
            Map<String, Object> payload
    ) {
    }

    // ── M7 财务追缴 Agent 请求 DTO ──

    public record AgentRecordPaymentPromiseRequest(
            @NotNull UUID conversationId,
            @NotNull UUID messageId,
            UUID unitId,
            @NotNull UUID billId,
            @NotNull LocalDate promisedDate,
            BigDecimal amount
    ) {
    }

    public record AgentPauseCollectionDisputeRequest(
            @NotNull UUID unitId,
            @NotBlank @Size(max = 500) String reason,
            UUID sourceMessageId,
            UUID relatedWorkOrderId
    ) {
    }

    public record AgentSuggestCollectionRecoveryRequest(
            @NotNull UUID disputeId,
            @NotBlank @Size(max = 500) String comment
    ) {
    }

    public record AgentSendReminderRequest(
            @NotNull UUID collectionTaskId,
            @NotNull @Min(1) @Max(30) Integer scheduledDay,
            @NotBlank @Size(max = 64) String templateId
    ) {
    }
}
