package com.propertyagent.server.knowledge.api;

import java.util.UUID;

/**
 * 知识缺口写入门面（P018 §5.2.4）。
 *
 * <p>只接受服务端已验证的 Agent Run 绑定结果；问题原文在写库前由服务端确定性脱敏并
 * 归一化为指纹。每个 Run 至多贡献一次出现记录，重复/交错重试不重复累加。</p>
 */
public interface KnowledgeGapService {

    /**
     * 记录一次未命中/依据不足的知识缺口出现。
     *
     * @param occurrence 已绑定可信双域与 Agent Run 的出现记录
     * @return 是否写入（单小区 {@code OPEN} 达上限且为新指纹时返回 false，并写运营告警日志）
     */
    boolean recordOccurrence(KnowledgeGapOccurrence occurrence);

    /**
     * 缺口出现记录。
     *
     * @param tenantId  可信租户
     * @param communityId 可信小区
     * @param audience  受众（客服为 {@code OWNER}）
     * @param agentType 触发缺口收集的 Agent 类型
     * @param agentRunId 已持久化的 Agent Run（同 Run 幂等键）
     * @param reason    {@code NO_MATCH} 或 {@code INSUFFICIENT}（只用于日志与运营观测）
     * @param question  源业主消息原文（写库前脱敏与归一化）
     */
    record KnowledgeGapOccurrence(
            UUID tenantId,
            UUID communityId,
            String audience,
            String agentType,
            UUID agentRunId,
            String reason,
            String question) {
    }
}
