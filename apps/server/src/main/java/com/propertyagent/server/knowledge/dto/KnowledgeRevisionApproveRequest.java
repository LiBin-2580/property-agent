package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.Size;

/**
 * 审核批准待审修订版请求（契约 KnowledgeRevisionApproveRequest，P018）。
 *
 * @param confirmOwnerExposure         显式确认业主可见（写入差量审计）
 * @param overrideUnverifiedCitations  显式覆写未落地引用（高风险，须填原因）
 * @param overrideReason               覆写原因（最长 500 字符）
 */
public record KnowledgeRevisionApproveRequest(
        Boolean confirmOwnerExposure,
        Boolean overrideUnverifiedCitations,
        @Size(max = 500) String overrideReason) {

    public boolean ownerExposureConfirmed() {
        return Boolean.TRUE.equals(confirmOwnerExposure);
    }

    public boolean citationsOverridden() {
        return Boolean.TRUE.equals(overrideUnverifiedCitations);
    }
}
