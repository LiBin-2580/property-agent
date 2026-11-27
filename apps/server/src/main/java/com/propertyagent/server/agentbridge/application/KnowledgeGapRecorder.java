package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.customerservice.api.AgentMessageService;
import com.propertyagent.server.knowledge.api.KnowledgeGapService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * 工具侧知识缺口记录编排（P018 §5.2.4）。
 *
 * <p>只在客服 {@code create-work-item} 携带 {@code knowledgeGapReason} 时触发：
 * 经已验证的 Agent Run 载荷定位源业主消息，再交 knowledge 模块确定性脱敏、
 * 归一化指纹并写入每 Run 唯一的缺口出现记录。不依赖 Run 结束回调。</p>
 */
@Component
public class KnowledgeGapRecorder {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGapRecorder.class);

    /** 允许记录缺口的 Agent 类型（P018 Phase 1 仅客服）。 */
    static final String SUPPORTED_AGENT_TYPE = AgentRun.TYPE_CUSTOMER_SERVICE;

    private final AgentRunHandoffService handoffService;
    private final AgentMessageService agentMessageService;
    private final KnowledgeGapService knowledgeGapService;

    public KnowledgeGapRecorder(AgentRunHandoffService handoffService,
                                AgentMessageService agentMessageService,
                                KnowledgeGapService knowledgeGapService) {
        this.handoffService = handoffService;
        this.agentMessageService = agentMessageService;
        this.knowledgeGapService = knowledgeGapService;
    }

    /** 幂等门禁：仅客服 Agent 可携带 {@code knowledgeGapReason}。 */
    public void assertAllowed(ToolContext context, String knowledgeGapReason) {
        if (knowledgeGapReason == null) {
            return;
        }
        if (!SUPPORTED_AGENT_TYPE.equals(context.agentType())) {
            throw new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.BAD_REQUEST,
                    "仅客服 Agent 可上报知识缺口");
        }
    }

    /**
     * 在调用方事务内记录一次缺口（{@code ToolPipeline} 幂等 claim 之后执行）。
     *
     * @param context        可信工具上下文
     * @param conversationId 客服转人工的源对话
     * @param reason         {@code NO_MATCH} / {@code INSUFFICIENT}；null 表示不记录
     */
    @Transactional
    public void recordIfRequested(ToolContext context, UUID conversationId, String reason) {
        if (reason == null) {
            return;
        }
        // 缺口记录是辅助观测：入参异常、载荷缺失源消息或 Run 绑定不可用时只记日志，
        // 绝不让校验异常越过事务代理导致已完成的建单/转人工整体回滚。
        if (!SUPPORTED_AGENT_TYPE.equals(context.agentType())
                || (!"NO_MATCH".equals(reason) && !"INSUFFICIENT".equals(reason))) {
            log.warn("knowledge_gap_request_ignored tenantId={} communityId={} agentRunId={}"
                            + " agentType={} reason={}",
                    context.tenantId(), context.communityId(), context.agentRunId(),
                    context.agentType(), reason);
            return;
        }
        Optional<UUID> resolvedMessageId;
        try {
            resolvedMessageId = handoffService.findSourceMessageId(context, conversationId);
        } catch (RuntimeException failure) {
            log.warn("knowledge_gap_source_unavailable tenantId={} communityId={} agentRunId={}"
                            + " conversationId={} error={}",
                    context.tenantId(), context.communityId(), context.agentRunId(),
                    conversationId, failure.getMessage());
            return;
        }
        if (resolvedMessageId.isEmpty()) {
            log.warn("knowledge_gap_source_unavailable tenantId={} communityId={} agentRunId={}"
                            + " conversationId={}",
                    context.tenantId(), context.communityId(), context.agentRunId(), conversationId);
            return;
        }
        UUID messageId = resolvedMessageId.get();
        Optional<String> content = agentMessageService.findOwnerMessageContent(
                context.tenantId(), context.communityId(), conversationId, messageId);
        if (content.isEmpty() || content.get().isBlank()) {
            // 源消息缺失时保留人工升级主流程，不让辅助观测阻断 L3 转人工。
            log.warn("knowledge_gap_source_missing tenantId={} communityId={} agentRunId={}"
                            + " conversationId={} messageId={}",
                    context.tenantId(), context.communityId(), context.agentRunId(),
                    conversationId, messageId);
            return;
        }
        knowledgeGapService.recordOccurrence(new KnowledgeGapService.KnowledgeGapOccurrence(
                context.tenantId(),
                context.communityId(),
                WikiScope.KnowledgeAudience.OWNER,
                context.agentType(),
                context.agentRunId(),
                reason,
                content.get()));
    }
}
