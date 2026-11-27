package com.propertyagent.server.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 检索调试沙盒请求（契约 KnowledgeRetrievalSandboxRequest，P018 Phase 2/3，仅 ROLE-001）。 */
public record KnowledgeRetrievalSandboxRequest(
        @NotBlank @Size(max = 500) String question,
        String audience,
        String simulateRole) {

    public KnowledgeRetrievalSandboxRequest(String question) {
        this(question, null, null);
    }
}
