package com.propertyagent.server.knowledge.dto;

import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 轻量 Wiki 页面树响应（契约 KnowledgeTreeResponse，P018 Phase 2）。 */
public record KnowledgeTreeResponse(
        int total,
        boolean truncated,
        List<TreeNode> items) {

    public record TreeNode(
            UUID id,
            String slug,
            String title,
            String category,
            String pageType,
            String status,
            String workingVersionStatus,
            List<KnowledgeAudienceRule> audiences,
            Instant reviewDueAt,
            Instant updatedAt) {
    }
}
