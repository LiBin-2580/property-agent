package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeArticleEvent;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.knowledge.domain.KnowledgeCitation;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.domain.KnowledgeRevisionSummary;
import com.propertyagent.server.knowledge.domain.KnowledgeSection;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeCitationResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionDetailResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionHistoryItem;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionRollbackRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeTreeResponse;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleEventMapper;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Wiki 工作台轻量页面树与修订版历史/回滚应用服务（P018 Phase 2，Q1/Q2/Q7/Q12）。
 */
@Service
public class KnowledgeWorkbenchApplicationService {

    static final int MAX_TREE_NODES = 500;
    private static final int MAX_ROLLBACK_REASON = 300;
    private static final Set<String> PAGE_TYPES =
            Set.of("FAQ", "POLICY", "SOP", "TROUBLESHOOTING", "GLOSSARY");

    private static final Logger log = LoggerFactory.getLogger(KnowledgeWorkbenchApplicationService.class);

    private final KnowledgeArticleRepository articles;
    private final KnowledgeArticleEventMapper eventMapper;
    private final KnowledgeRevisionRepository revisions;
    private final KnowledgeAudienceRepository audiences;
    private final KnowledgeContentGuardService contentGuard;
    private final KnowledgeReadAccessService readAccess;
    private final KnowledgeArticleApplicationService articleService;
    private final AuditEventService auditEvents;

    public KnowledgeWorkbenchApplicationService(
            KnowledgeArticleRepository articles,
            KnowledgeArticleEventMapper eventMapper,
            KnowledgeRevisionRepository revisions,
            KnowledgeAudienceRepository audiences,
            KnowledgeContentGuardService contentGuard,
            KnowledgeReadAccessService readAccess,
            KnowledgeArticleApplicationService articleService,
            AuditEventService auditEvents) {
        this.articles = articles;
        this.eventMapper = eventMapper;
        this.revisions = revisions;
        this.audiences = audiences;
        this.contentGuard = contentGuard;
        this.readAccess = readAccess;
        this.articleService = articleService;
        this.auditEvents = auditEvents;
    }

    /** 轻量 Wiki 页面树（最多 500 节点，不含正文；ROLE-002/003 按活角色裁剪且隐藏工作修订版状态）。 */
    @Transactional(readOnly = true)
    public KnowledgeTreeResponse getTree(String status, String keyword, String category,
                                         String audience, String pageType, String revisionStatus) {
        KnowledgeReadAccessService.ReadAccess access = readAccess.resolve();
        TenantContext ctx = access.context();
        String validatedStatus = validateStatus(status);
        String validatedCategory = validateCategory(category);
        String validatedAudience = validateAudience(audience);
        String validatedPageType = validatePageType(pageType);
        String validatedRevisionStatus = validateRevisionStatus(revisionStatus);
        String normalizedKeyword = normalizeKeyword(keyword);

        if (!readAccess.canQueryStatus(access, validatedStatus)) {
            return new KnowledgeTreeResponse(0, false, List.of());
        }
        if (!access.manager() && validatedRevisionStatus != null
                && !"PUBLISHED".equals(validatedRevisionStatus)) {
            return new KnowledgeTreeResponse(0, false, List.of());
        }
        String effectiveStatus = access.manager() ? validatedStatus : "PUBLISHED";

        List<KnowledgeArticle> fetched = articles.listTreeNodes(ctx.tenantId(), ctx.communityId(),
                effectiveStatus, normalizedKeyword, validatedCategory, validatedAudience,
                validatedPageType, validatedRevisionStatus, access.visibilityAudiencesCsv(),
                access.visibilityRolesCsv(), MAX_TREE_NODES + 1);
        if (fetched.isEmpty()) {
            return new KnowledgeTreeResponse(0, false, List.of());
        }
        boolean truncated = fetched.size() > MAX_TREE_NODES;
        List<KnowledgeArticle> bounded = truncated ? fetched.subList(0, MAX_TREE_NODES) : fetched;
        List<UUID> ids = bounded.stream().map(KnowledgeArticle::getId).toList();
        Map<UUID, List<KnowledgeAudienceRule>> rulesByArticle =
                audiences.listByArticleIds(ctx.tenantId(), ctx.communityId(), ids);
        Map<UUID, String> workingStatusByArticle = new LinkedHashMap<>();
        if (access.manager()) {
            for (KnowledgeRevisionSummary summary : revisions.listRevisionSummaries(
                    ctx.tenantId(), ctx.communityId(), ids)) {
                if (KnowledgeRevision.STATUS_DRAFT.equals(summary.status())
                        || KnowledgeRevision.STATUS_IN_REVIEW.equals(summary.status())) {
                    workingStatusByArticle.put(summary.articleId(), summary.status());
                }
            }
        }
        List<KnowledgeTreeResponse.TreeNode> nodes = bounded.stream()
                .map(article -> new KnowledgeTreeResponse.TreeNode(
                        article.getId(),
                        article.getSlug(),
                        article.getTitle(),
                        article.getCategory(),
                        article.getPageType(),
                        article.getStatus(),
                        access.manager() ? workingStatusByArticle.get(article.getId()) : null,
                        rulesByArticle.getOrDefault(article.getId(), List.of()),
                        article.getReviewDueAt(),
                        article.getUpdatedAt()))
                .toList();
        return new KnowledgeTreeResponse(nodes.size(), truncated, nodes);
    }

    /** 知识页修订版历史列表（仅 ROLE-001，按 revisionNo DESC）。 */
    @Transactional(readOnly = true)
    public List<KnowledgeRevisionHistoryItem> listRevisions(UUID articleId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可查看修订版历史").context();
        articles.findArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在"));
        return revisions.listRevisions(ctx.tenantId(), ctx.communityId(), articleId).stream()
                .map(rev -> new KnowledgeRevisionHistoryItem(
                        rev.id(), rev.versionNo(), rev.status(), rev.sourceKind(),
                        rev.parentVersionId(), rev.curationJobId(), rev.sourceGapId(),
                        rev.title(), rev.summary(), rev.reviewedBy(), rev.reviewedAt(),
                        rev.publishedBy(), rev.publishedAt(), rev.rejectReason(),
                        rev.createdBy(), rev.createdAt()))
                .toList();
    }

    /** 指定修订版完整详情（含章节、引用与告警；仅 ROLE-001）。 */
    @Transactional(readOnly = true)
    public KnowledgeRevisionDetailResponse getRevision(UUID articleId, UUID revisionId) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可查看修订版详情").context();
        KnowledgeRevision rev = revisions.findRevisionById(
                        ctx.tenantId(), ctx.communityId(), articleId, revisionId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "修订版不存在"));
        List<KnowledgeSection> sections = revisions.listSections(ctx.tenantId(), ctx.communityId(), rev.id());
        List<KnowledgeCitation> citations = revisions.listCitations(ctx.tenantId(), ctx.communityId(), rev.id());
        KnowledgeContentGuardService.Warnings warnings = contentGuard.scan(rev.contentMd());
        return new KnowledgeRevisionDetailResponse(
                rev.id(),
                rev.articleId(),
                rev.versionNo(),
                rev.title(),
                rev.summary(),
                rev.aliases(),
                rev.category(),
                rev.contentMd(),
                rev.headings(),
                rev.status(),
                rev.sourceKind(),
                rev.parentVersionId(),
                rev.curationJobId(),
                rev.sourceGapId(),
                rev.reviewedBy(),
                rev.reviewedAt(),
                rev.publishedBy(),
                rev.publishedAt(),
                rev.rejectReason(),
                sections.stream().map(sec -> new KnowledgeRevisionDetailResponse.SectionItem(
                        sec.id(), sec.ordinal(), sec.heading(), sec.headingPath(),
                        sec.anchor(), sec.content(), sec.charCount())).toList(),
                citations.stream().map(citation -> new KnowledgeCitationResponse(
                        citation.id(), citation.sectionId(), citation.sourceType(),
                        citation.sourceRefText(), citation.locator(), citation.quote(),
                        citation.verified(), citation.sourceArchived())).toList(),
                warnings.piiWarnings(),
                warnings.dynamicFactWarnings(),
                rev.createdAt());
    }

    /**
     * 修订版回滚（Q2/Q7，仅 ROLE-001）：
     * <ul>
     *   <li>仅允许目标修订版处于 {@code SUPERSEDED}（历史曾发布态，含 {@code DISABLED} 页恢复）；</li>
     *   <li>存在活跃工作修订版（{@code DRAFT}/{@code IN_REVIEW}）统一返 {@code 409 WORKING_REVISION_EXISTS}；</li>
     *   <li>原样克隆章节与历史引用（不因 90 天归档二次阻断），保持页面当前 {@code audiences/slug/page_type} 不变；</li>
     *   <li>{@code PUBLISH} 走 I5 原子发布并递增 Lock Version；{@code DRAFT} 只写草稿不改 Lock Version（I8）。</li>
     * </ul>
     */
    @Transactional
    public KnowledgeArticleResponse rollbackRevision(UUID articleId, UUID revisionId,
                                                     KnowledgeRevisionRollbackRequest request) {
        TenantContext ctx = readAccess.requireManager("仅物业经理可执行修订版回滚").context();
        KnowledgeArticle article = articles.lockArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在"));
        KnowledgeRevision target = revisions.findRevisionById(
                        ctx.tenantId(), ctx.communityId(), articleId, revisionId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "目标修订版不存在"));
        if (!KnowledgeRevision.STATUS_SUPERSEDED.equals(target.status())) {
            throw new BusinessException("INVALID_ROLLBACK_TARGET", HttpStatus.CONFLICT,
                    "仅支持回滚到历史已替代（SUPERSEDED）的修订版");
        }
        if (revisions.findWorkingVersion(ctx.tenantId(), ctx.communityId(), articleId).isPresent()) {
            throw new BusinessException("WORKING_REVISION_EXISTS", HttpStatus.CONFLICT,
                    "当前存在活跃工作修订版，请先发布、审核或丢弃后再回滚");
        }

        String mode = request == null ? "PUBLISH" : request.effectiveMode();
        if (!"PUBLISH".equals(mode) && !"DRAFT".equals(mode)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "回滚模式无效");
        }
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? null : truncate(request.reason().trim(), MAX_ROLLBACK_REASON);

        int nextVersionNo = revisions.maxVersionNo(ctx.tenantId(), ctx.communityId(), articleId) + 1;
        Instant now = Instant.now();
        KnowledgeRevision clone = new KnowledgeRevision(
                UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), articleId, nextVersionNo,
                target.title(), target.summary(), target.aliases(), target.category(),
                target.contentMd(), target.headings(), target.contentHash(),
                KnowledgeRevision.STATUS_DRAFT, KnowledgeRevision.SOURCE_ROLLBACK,
                target.id(), null, null, null, null, null, null, null,
                ctx.operatorId(), now, now);
        revisions.insertVersion(clone);
        Map<String, UUID> sectionIds = revisions.copySections(
                ctx.tenantId(), ctx.communityId(), target.id(), clone.id());
        revisions.copyCitations(ctx.tenantId(), ctx.communityId(), target.id(), clone.id(), sectionIds);

        String fromStatus = article.getStatus();
        Map<String, Object> auditContext = new LinkedHashMap<>();
        auditContext.put("mode", mode);
        auditContext.put("targetVersionId", target.id().toString());
        auditContext.put("targetRevisionNo", target.versionNo());
        auditContext.put("newVersionId", clone.id().toString());
        auditContext.put("newRevisionNo", nextVersionNo);

        if ("PUBLISH".equals(mode)) {
            KnowledgeRevision currentPublished = revisions.findPublishedVersion(
                    ctx.tenantId(), ctx.communityId(), articleId).orElse(null);
            if (currentPublished != null) {
                auditContext.put("previousPublishedVersionId", currentPublished.id().toString());
                auditContext.put("previousPublishedRevisionNo", currentPublished.versionNo());
                revisions.updateStatus(ctx.tenantId(), ctx.communityId(), currentPublished.id(),
                        KnowledgeRevision.STATUS_SUPERSEDED, ctx.operatorId(), null, null);
            }
            revisions.updateStatus(ctx.tenantId(), ctx.communityId(), clone.id(),
                    KnowledgeRevision.STATUS_PUBLISHED, ctx.operatorId(), ctx.operatorId(), null);
            articles.markPublished(ctx.tenantId(), ctx.communityId(), articleId, clone.id(),
                    clone.title(), clone.contentMd(), clone.category(), article.getPageType(),
                    ctx.operatorId());
            KnowledgeArticle updated = articles.findArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                    .orElse(article);
            insertEvent(ctx, updated, "PUBLISHED", fromStatus, "PUBLISHED");
            // 回滚仅恢复历史修订版正文与引用，严禁顺带转正未批准的 AI PROPOSED 链接
            auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                    Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                    ctx.operatorId(), null, null, "KNOWLEDGE_REVISION_ROLLBACK", "L2",
                    "knowledge_article", articleId, fromStatus, "PUBLISHED",
                    AuditEventService.RESULT_SUCCESS, reason, null, auditContext));
        } else {
            auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                    Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                    ctx.operatorId(), null, null, "KNOWLEDGE_REVISION_ROLLBACK", "L2",
                    "knowledge_article", articleId, fromStatus, fromStatus,
                    AuditEventService.RESULT_SUCCESS, reason, null, auditContext));
        }
        log.info("修订版回滚 operatorId={} articleId={} targetRevisionNo={} newRevisionNo={} mode={}",
                ctx.operatorId(), articleId, target.versionNo(), nextVersionNo, mode);
        return articleService.getKnowledgeArticle(articleId);
    }

    private void insertEvent(TenantContext ctx, KnowledgeArticle article, String action,
                             String fromStatus, String toStatus) {
        KnowledgeArticleEvent event = new KnowledgeArticleEvent();
        event.setId(UUID.randomUUID());
        event.setTenantId(ctx.tenantId());
        event.setCommunityId(ctx.communityId());
        event.setArticleId(article.getId());
        event.setAction(action);
        event.setFromStatus(fromStatus);
        event.setToStatus(toStatus);
        event.setOperatedBy(ctx.operatorId());
        event.setVersion(article.getVersion() == null ? null : article.getVersion().intValue());
        event.setOccurredAt(Instant.now());
        eventMapper.insert(event);
    }

    private static String validateStatus(String raw) {
        if (raw == null) {
            return null;
        }
        if ("DRAFT".equals(raw) || "PUBLISHED".equals(raw) || "DISABLED".equals(raw)) {
            return raw;
        }
        throw validationFailed();
    }

    private static String validateCategory(String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.length() > 64) {
            throw validationFailed();
        }
        return raw;
    }

    private static String validateAudience(String raw) {
        if (raw == null) {
            return null;
        }
        if (!KnowledgeAudienceRule.KNOWN_AUDIENCES.contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private static String validatePageType(String raw) {
        if (raw == null) {
            return null;
        }
        if (!PAGE_TYPES.contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private static String validateRevisionStatus(String raw) {
        if (raw == null) {
            return null;
        }
        if (!Set.of(KnowledgeRevision.STATUS_DRAFT, KnowledgeRevision.STATUS_IN_REVIEW,
                KnowledgeRevision.STATUS_PUBLISHED).contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private static String normalizeKeyword(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 200) {
            throw validationFailed();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BusinessException validationFailed() {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "知识树查询参数无效");
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
