package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** 手动关联已发布知识页并标记缺口已解决（契约 KnowledgeGapResolveRequest，P018 Phase 2）。 */
public record KnowledgeGapResolveRequest(
        @NotNull UUID articleId) {
}
