package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeArticleApplicationService;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeArticlePage;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleUpdateRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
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

    public KnowledgeArticleController(KnowledgeArticleApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping("/knowledge/articles")
    public KnowledgeArticlePage listKnowledgeArticles(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return applicationService.listKnowledgeArticles(status, offset, limit);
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
}