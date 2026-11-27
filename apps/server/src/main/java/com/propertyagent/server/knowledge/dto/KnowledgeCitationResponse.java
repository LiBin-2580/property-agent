package com.propertyagent.server.knowledge.dto;

import java.time.Instant;
import java.util.UUID;

/** 来源引用响应（契约 KnowledgeCitationResponse）。 */
public record KnowledgeCitationResponse(
        UUID id,
        UUID sectionId,
        String sourceType,
        String sourceRefText,
        String locator,
        String quote,
        boolean verified,
        boolean sourceArchived) {
}
