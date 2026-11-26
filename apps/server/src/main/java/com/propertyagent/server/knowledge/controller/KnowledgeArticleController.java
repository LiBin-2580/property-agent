package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeArticleApplicationService;
import com.propertyagent.server.knowledge.application.KnowledgeComparisonService;
import com.propertyagent.server.knowledge.application.KnowledgeDocumentImportApplicationService;
import com.propertyagent.server.knowledge.application.SourceWorkflowOutcome;
import com.propertyagent.server.knowledge.dto.KnowledgeDocumentImportResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeArticlePage;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleUpdateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeAudienceUpdateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeComparison;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionApproveRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeWorkingRevisionEditRequest;
import com.propertyagent.server.shared.RequestScopeGuard;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 知识库端点（契约 tag：knowledge）。
 *
 * <p>只做协议适配（编码约定 §2.3），业务与事务在 Application Service 内；
 * 路由角色门禁见 SecurityConfig（GET 全员 ROLE-001/002/003，写操作仅
 * ROLE-001，契约 x-roles）。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Validated
public class KnowledgeArticleController {

    private final KnowledgeArticleApplicationService applicationService;
    private final KnowledgeDocumentImportApplicationService documentImportService;
    private final KnowledgeComparisonService comparisons;

    public KnowledgeArticleController(KnowledgeArticleApplicationService applicationService,
                                      KnowledgeDocumentImportApplicationService documentImportService,
                                      KnowledgeComparisonService comparisons) {
        this.applicationService = applicationService;
        this.documentImportService = documentImportService;
        this.comparisons = comparisons;
    }

    @GetMapping("/knowledge/articles/compare-options")
    public ResponseEntity<KnowledgeComparison.Options> listKnowledgeComparisonOptions(
            @RequestParam(required = false) String keyword, @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expectedScope) {
        RequestScopeGuard.requireMatch(expectedScope, "KNOWLEDGE_SCOPE_CHANGED", "当前账号或小区已变化");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(comparisons.options(keyword, offset, limit));
    }

    @GetMapping("/knowledge/articles/compare")
    public ResponseEntity<KnowledgeComparison> comparePublishedKnowledgeArticles(
            @RequestParam UUID leftId, @RequestParam long leftVersion,
            @RequestParam UUID rightId, @RequestParam long rightVersion,
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expectedScope) {
        RequestScopeGuard.requireMatch(expectedScope, "KNOWLEDGE_SCOPE_CHANGED", "当前账号或小区已变化");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(comparisons.compare(leftId, leftVersion, rightId, rightVersion));
    }

    @PostMapping("/knowledge/documents/import")
    public ResponseEntity<?> importKnowledgeDocument(
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") String title,
            @RequestParam(value = "category", required = false) String category,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        SourceWorkflowOutcome<KnowledgeDocumentImportResponse> outcome =
                documentImportService.importDocument(file, title, category, idempotencyKey);
        boolean replayed = outcome.replayed();
        if (outcome.success() != null) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .header("Idempotency-Replayed", Boolean.toString(replayed))
                    .body(outcome.success());
        }
        return KnowledgeUploadProblemResponses.failure(outcome);
    }

    /**
     * 知识条目列表（契约 listKnowledgeArticles）。全部参数以 String 接收、
     * 由应用服务统一校验并输出固定安全 400，避免框架层类型绑定异常携带
     * rejectedValue（M0 取证 evidence §3.1）。
     */
    @GetMapping("/knowledge/articles")
    public KnowledgeArticlePage listKnowledgeArticles(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String audience,
            @RequestParam(required = false) String pageType,
            @RequestParam(required = false) String revisionStatus,
            @RequestParam(required = false) String offset,
            @RequestParam(required = false) String limit) {
        return applicationService.listKnowledgeArticles(status, keyword, category, audience,
                pageType, revisionStatus, offset, limit);
    }

    @PostMapping("/knowledge/articles")
    @ResponseStatus(HttpStatus.CREATED)
    public KnowledgeArticleResponse createKnowledgeArticle(
            @Valid @RequestBody KnowledgeArticleCreateRequest request) {
        return applicationService.createKnowledgeArticle(request);
    }

    @GetMapping("/knowledge/articles/{articleId}")
    public KnowledgeArticleResponse getKnowledgeArticle(@PathVariable UUID articleId) {
        return applicationService.getKnowledgeArticle(articleId);
    }

    @PutMapping("/knowledge/articles/{articleId}")
    public KnowledgeArticleResponse updateKnowledgeArticle(
            @PathVariable UUID articleId,
            @Valid @RequestBody KnowledgeArticleUpdateRequest request) {
        return applicationService.updateKnowledgeArticle(articleId, request);
    }

    @PostMapping("/knowledge/articles/{articleId}/publish")
    public KnowledgeArticleResponse publishKnowledgeArticle(@PathVariable UUID articleId) {
        return applicationService.publishKnowledgeArticle(articleId);
    }

    @PostMapping("/knowledge/articles/{articleId}/disable")
    public KnowledgeArticleResponse disableKnowledgeArticle(@PathVariable UUID articleId) {
        return applicationService.disableKnowledgeArticle(articleId);
    }

    /** 查询当前工作修订版详情（契约 getKnowledgeWorkingRevision，P018）。 */
    @GetMapping("/knowledge/articles/{articleId}/working-revision")
    public KnowledgeRevisionResponse getKnowledgeWorkingRevision(@PathVariable UUID articleId) {
        return applicationService.getKnowledgeWorkingRevision(articleId);
    }

    /** 原地微调待审修订版（契约 editKnowledgeReviewRevision，P018）。 */
    @PutMapping("/knowledge/articles/{articleId}/working-revision")
    public KnowledgeRevisionResponse editKnowledgeReviewRevision(
            @PathVariable UUID articleId,
            @Valid @RequestBody KnowledgeWorkingRevisionEditRequest request) {
        return applicationService.editKnowledgeReviewRevision(articleId, request);
    }

    /** 丢弃或退回活跃工作修订版（契约 discardKnowledgeWorkingRevision，P018）。 */
    @DeleteMapping("/knowledge/articles/{articleId}/working-revision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discardKnowledgeWorkingRevision(
            @PathVariable UUID articleId,
            @RequestParam(required = false) String reason) {
        applicationService.discardKnowledgeWorkingRevision(articleId, reason);
    }

    /** 审核批准并发布待审修订版（契约 approveKnowledgeWorkingRevision，P018）。 */
    @PostMapping("/knowledge/articles/{articleId}/working-revision/approve")
    public KnowledgeArticleResponse approveKnowledgeWorkingRevision(
            @PathVariable UUID articleId,
            @RequestBody(required = false) @Valid KnowledgeRevisionApproveRequest request) {
        return applicationService.approveKnowledgeWorkingRevision(articleId, request);
    }

    /** 更新知识页受众与角色白名单（契约 updateKnowledgeArticleAudiences，P018 I9）。 */
    @PutMapping("/knowledge/articles/{articleId}/audiences")
    public KnowledgeArticleResponse updateKnowledgeArticleAudiences(
            @PathVariable UUID articleId,
            @Valid @RequestBody KnowledgeAudienceUpdateRequest request) {
        return applicationService.updateKnowledgeArticleAudiences(articleId, request);
    }
}
