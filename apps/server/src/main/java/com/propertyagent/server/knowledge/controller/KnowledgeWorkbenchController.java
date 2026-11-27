package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeLinkApplicationService;
import com.propertyagent.server.knowledge.application.KnowledgeRetrievalSandboxApplicationService;
import com.propertyagent.server.knowledge.application.KnowledgeWorkbenchApplicationService;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeLinkCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeLinksResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeLinksResponse.LinkItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeRetrievalSandboxResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionDetailResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionHistoryItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionRollbackRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeTreeResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Wiki 工作台扩展端点：轻量页面树、修订版历史与回滚、双向链接治理（P018 Phase 2）。
 */
@RestController
@RequestMapping("/api/v1/knowledge")
@Validated
public class KnowledgeWorkbenchController {

    private final KnowledgeWorkbenchApplicationService workbenchService;
    private final KnowledgeLinkApplicationService linkService;
    private final KnowledgeRetrievalSandboxApplicationService sandboxService;

    public KnowledgeWorkbenchController(
            KnowledgeWorkbenchApplicationService workbenchService,
            KnowledgeLinkApplicationService linkService,
            KnowledgeRetrievalSandboxApplicationService sandboxService) {
        this.workbenchService = workbenchService;
        this.linkService = linkService;
        this.sandboxService = sandboxService;
    }

    @PostMapping("/retrieval-sandbox")
    public KnowledgeRetrievalSandboxResponse runKnowledgeRetrievalSandbox(
            @Valid @RequestBody KnowledgeRetrievalSandboxRequest request) {
        return sandboxService.run(request);
    }

    @GetMapping("/tree")
    public KnowledgeTreeResponse getKnowledgeTree(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String audience,
            @RequestParam(required = false) String pageType,
            @RequestParam(required = false) String revisionStatus) {
        return workbenchService.getTree(status, keyword, category, audience, pageType, revisionStatus);
    }

    @GetMapping("/articles/{articleId}/revisions")
    public List<KnowledgeRevisionHistoryItem> listKnowledgeArticleRevisions(
            @PathVariable UUID articleId) {
        return workbenchService.listRevisions(articleId);
    }

    @GetMapping("/articles/{articleId}/revisions/{revisionId}")
    public KnowledgeRevisionDetailResponse getKnowledgeArticleRevision(
            @PathVariable UUID articleId,
            @PathVariable UUID revisionId) {
        return workbenchService.getRevision(articleId, revisionId);
    }

    @PostMapping("/articles/{articleId}/revisions/{revisionId}/rollback")
    public KnowledgeArticleResponse rollbackKnowledgeArticleRevision(
            @PathVariable UUID articleId,
            @PathVariable UUID revisionId,
            @RequestBody(required = false) @Valid KnowledgeRevisionRollbackRequest request) {
        return workbenchService.rollbackRevision(articleId, revisionId, request);
    }

    @GetMapping("/articles/{articleId}/links")
    public KnowledgeLinksResponse listKnowledgeArticleLinks(@PathVariable UUID articleId) {
        return linkService.listLinks(articleId);
    }

    @PostMapping("/articles/{articleId}/links")
    @ResponseStatus(HttpStatus.CREATED)
    public LinkItem createKnowledgeArticleLink(
            @PathVariable UUID articleId,
            @Valid @RequestBody KnowledgeLinkCreateRequest request) {
        return linkService.createLink(articleId, request);
    }

    @PostMapping("/articles/{articleId}/links/{linkId}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void approveKnowledgeArticleLink(@PathVariable UUID articleId,
                                            @PathVariable UUID linkId) {
        linkService.approveLink(articleId, linkId);
    }

    @PostMapping("/articles/{articleId}/links/{linkId}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rejectKnowledgeArticleLink(@PathVariable UUID articleId,
                                           @PathVariable UUID linkId) {
        linkService.rejectLink(articleId, linkId);
    }

    @DeleteMapping("/articles/{articleId}/links/{linkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteKnowledgeArticleLink(@PathVariable UUID articleId,
                                           @PathVariable UUID linkId) {
        linkService.deleteLink(articleId, linkId);
    }
}
