package com.propertyagent.server.knowledge.application;

/** V30 来源上传结果：成功快照、可持久化失败或 24h 重放标记（导入与待编译来源共用）。 */
public record SourceWorkflowOutcome<T>(T success, DocumentImportProblem failure, boolean replayed) {

    public static <T> SourceWorkflowOutcome<T> success(T response, boolean replayed) {
        return new SourceWorkflowOutcome<>(response, null, replayed);
    }

    public static <T> SourceWorkflowOutcome<T> failure(DocumentImportProblem problem, boolean replayed) {
        return new SourceWorkflowOutcome<>(null, problem, replayed);
    }
}
