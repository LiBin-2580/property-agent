package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeCurationSourceApplicationService;
import com.propertyagent.server.knowledge.application.SourceWorkflowOutcome;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationSourceResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 待编译知识来源端点（契约 tag：knowledge，P018）。
 *
 * <p>复用 V30 安全解析与幂等模型，仅落库来源文档，不强建空草稿；
 * 路由角色门禁见 SecurityConfig（仅 ROLE-001）。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class KnowledgeCurationController {

    private final KnowledgeCurationSourceApplicationService sources;

    public KnowledgeCurationController(KnowledgeCurationSourceApplicationService sources) {
        this.sources = sources;
    }

    @PostMapping("/knowledge/curation-sources")
    public ResponseEntity<?> uploadKnowledgeCurationSource(
            @RequestParam("file") MultipartFile file,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        SourceWorkflowOutcome<KnowledgeCurationSourceResponse> outcome =
                sources.uploadCurationSource(file, idempotencyKey);
        if (outcome.success() != null) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .header("Idempotency-Replayed", Boolean.toString(outcome.replayed()))
                    .body(outcome.success());
        }
        return KnowledgeUploadProblemResponses.failure(outcome);
    }
}
