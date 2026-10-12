package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.dto.KnowledgeDocumentImportResponse;

/** 首次成功或持久化重放结果。 */
public record DocumentImportOutcome(
        int httpStatus,
        boolean replayed,
        KnowledgeDocumentImportResponse success,
        DocumentImportProblem failure
) {
    public static DocumentImportOutcome success(KnowledgeDocumentImportResponse response, boolean replayed) {
        return new DocumentImportOutcome(201, replayed, response, null);
    }

    public static DocumentImportOutcome failure(DocumentImportProblem problem, boolean replayed) {
        return new DocumentImportOutcome(problem.status().value(), replayed, null, problem);
    }
}
