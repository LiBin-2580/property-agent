package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.application.AgentRunContextResolver;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolPipeline;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.billing.api.BillSummaryQueryService;
import com.propertyagent.server.customerservice.api.AgentMessageService;
import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.shared.BusinessException;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Agent 工具端点（x-internal + serviceAuth，X-Agent-Run-Id 必填）。
 *
 * <p>M4 阶段 4 个工具：query-context/knowledge-search/reply-message/create-work-item。</p>
 */
@RestController
@RequestMapping("/internal/agent-tools")
public class AgentToolController {

    private final AgentRunContextResolver contextResolver;
    private final ToolPipeline toolPipeline;
    private final ConversationContextQueryService conversationContextQueryService;
    private final KnowledgeSearchService knowledgeSearchService;
    private final BillSummaryQueryService billSummaryQueryService;
    private final WorkItemService workItemService;
    private final AgentMessageService agentMessageService;

    public AgentToolController(AgentRunContextResolver contextResolver,
                               ToolPipeline toolPipeline,
                               ConversationContextQueryService conversationContextQueryService,
                               KnowledgeSearchService knowledgeSearchService,
                               BillSummaryQueryService billSummaryQueryService,
                               WorkItemService workItemService,
                               AgentMessageService agentMessageService) {
        this.contextResolver = contextResolver;
        this.toolPipeline = toolPipeline;
        this.conversationContextQueryService = conversationContextQueryService;
        this.knowledgeSearchService = knowledgeSearchService;
        this.billSummaryQueryService = billSummaryQueryService;
        this.workItemService = workItemService;
        this.agentMessageService = agentMessageService;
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
}
