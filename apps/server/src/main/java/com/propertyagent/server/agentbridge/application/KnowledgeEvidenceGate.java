package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.knowledge.api.KnowledgeWikiService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 客服回答引用证据门禁（P018 §5.2，TOCTOU 硬防线）。
 *
 * <p>在 {@code reply-message} 的幂等 claim 之前执行：客服 {@code ANSWER} 必须携带
 * 非空来源，且每条来源的 {@code sectionId} 仍归属当前双域、修订版等于页面
 * {@code published_version_id}、页面 {@code PUBLISHED} 且具备 {@code OWNER} 受众。
 * 任一不满足抛 {@code 409 KNOWLEDGE_EVIDENCE_INVALID}，不写幂等记录与消息；
 * {@code CLARIFY} 追问保持允许空引用。</p>
 */
@Component
public class KnowledgeEvidenceGate {

    /** Agent 回复类型（契约 AgentReplyRequest.kind）。 */
    static final String KIND_ANSWER = "ANSWER";

    private final KnowledgeWikiService knowledgeWikiService;

    public KnowledgeEvidenceGate(KnowledgeWikiService knowledgeWikiService) {
        this.knowledgeWikiService = knowledgeWikiService;
    }

    /**
     * @param context    可信工具上下文（Agent 类型与双域只来自 Run）
     * @param kind       ANSWER / CLARIFY
     * @param sectionIds 来源章节 ID；来源为 null 时整项为 null
     */
    public void assertEvidence(ToolContext context, String kind, List<UUID> sectionIds) {
        if (!AgentRun.TYPE_CUSTOMER_SERVICE.equals(context.agentType())
                || !KIND_ANSWER.equals(kind)) {
            return;
        }
        if (sectionIds == null || sectionIds.isEmpty()) {
            throw new BusinessException("KNOWLEDGE_EVIDENCE_INVALID", HttpStatus.CONFLICT,
                    "客服回答必须引用至少一个已发布知识章节");
        }
        if (sectionIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw new BusinessException("KNOWLEDGE_EVIDENCE_INVALID", HttpStatus.CONFLICT,
                    "客服回答的每条引用都必须携带章节标识");
        }
        knowledgeWikiService.assertEvidenceSections(
                WikiScope.customerService(context.tenantId(), context.communityId()), sectionIds);
    }
}
