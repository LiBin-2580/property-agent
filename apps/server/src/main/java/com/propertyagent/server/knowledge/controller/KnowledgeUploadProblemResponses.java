package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.SourceWorkflowOutcome;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.util.Locale;

/** 知识来源上传失败响应（Problem Details）的单一映射，导入与待编译来源共用。 */
final class KnowledgeUploadProblemResponses {

    private KnowledgeUploadProblemResponses() {
    }

    static ResponseEntity<Object> failure(SourceWorkflowOutcome<?> outcome) {
        var failure = outcome.failure();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(failure.status(), failure.detail());
        problem.setType(URI.create("urn:problem:" + failure.code().toLowerCase(Locale.ROOT)));
        problem.setTitle(failure.code());
        problem.setProperty("code", failure.code());
        return ResponseEntity.status(failure.status())
                .header("Idempotency-Replayed", Boolean.toString(outcome.replayed()))
                .body(problem);
    }
}
