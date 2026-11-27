package com.propertyagent.server.knowledge.controller;

import com.propertyagent.server.knowledge.application.KnowledgeGapAdminApplicationService;
import com.propertyagent.server.knowledge.dto.KnowledgeGapPage;
import com.propertyagent.server.knowledge.dto.KnowledgeGapResolveRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 脱敏知识缺口管理端点（P018 Phase 2，仅 ROLE-001）。
 */
@RestController
@RequestMapping("/api/v1/knowledge/gaps")
@Validated
public class KnowledgeGapController {

    private final KnowledgeGapAdminApplicationService gapService;

    public KnowledgeGapController(KnowledgeGapAdminApplicationService gapService) {
        this.gapService = gapService;
    }

    @GetMapping
    public KnowledgeGapPage listKnowledgeGaps(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String audience,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String offset,
            @RequestParam(required = false) String limit) {
        return gapService.listGaps(status, audience, keyword, offset, limit);
    }

    @PostMapping("/{gapId}/ignore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ignoreKnowledgeGap(@PathVariable UUID gapId) {
        gapService.ignoreGap(gapId);
    }

    @PostMapping("/{gapId}/reopen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reopenKnowledgeGap(@PathVariable UUID gapId) {
        gapService.reopenGap(gapId);
    }

    @PostMapping("/{gapId}/resolve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolveKnowledgeGap(@PathVariable UUID gapId,
                                    @Valid @RequestBody KnowledgeGapResolveRequest request) {
        gapService.resolveGap(gapId, request.articleId());
    }
}
