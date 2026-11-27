package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 修订版回滚请求（契约 KnowledgeRevisionRollbackRequest，P018 Phase 2）。 */
public record KnowledgeRevisionRollbackRequest(
        @Pattern(regexp = "PUBLISH|DRAFT", message = "回滚模式无效") String mode,
        @Size(max = 300) String reason) {

    public String effectiveMode() {
        return (mode == null || mode.isBlank()) ? "PUBLISH" : mode;
    }
}
