package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeCurationJobApplicationService;
import com.propertyagent.server.knowledge.application.KnowledgeCurationSourceApplicationService;
import com.propertyagent.server.knowledge.application.SourceWorkflowOutcome;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationJobCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationJobResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationSourceResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

/**
 * 待编译知识来源与策展作业端点（契约 tag：knowledge，P018）。
 *
 * <p>路由角色门禁见 SecurityConfig（仅 ROLE-001）；服务内再按库内活角色复核。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class KnowledgeCurationController {

    private final KnowledgeCurationSourceApplicationService sources;
    private final KnowledgeCurationJobApplicationService jobs;

    public KnowledgeCurationController(KnowledgeCurationSourceApplicationService sources,
                                       KnowledgeCurationJobApplicationService jobs) {
        this.sources = sources;
        this.jobs = jobs;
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

    @PostMapping("/knowledge/curation-jobs")
    public ResponseEntity<KnowledgeCurationJobResponse> createKnowledgeCurationJob(
            @Valid @RequestBody KnowledgeCurationJobCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(jobs.create(request, idempotencyKey));
    }

    @GetMapping("/knowledge/curation-jobs/{jobId}")
    public KnowledgeCurationJobResponse getKnowledgeCurationJob(@PathVariable UUID jobId) {
        return jobs.get(jobId);
    }
}
