package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeArticleEvent;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.knowledge.domain.KnowledgeCitation;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.domain.KnowledgeRevisionSummary;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeArticlePage;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeArticleUpdateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeAudienceRuleRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeAudienceUpdateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeCitationResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeCitationEditRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionApproveRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeRevisionResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeWorkingRevisionEditRequest;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleEventMapper;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeCurationJobRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 知识页应用服务（FR-CS-001；P018 STATE-KB-001 双状态机；ADR-025）。
 *
 * <p>核心约定：</p>
 * <ul>
 *   <li><b>知识页</b> {@code knowledge_article} 只承载身份与运营元数据，{@code version}
 *       是乐观锁版本（Lock Version）；</li>
 *   <li><b>内容修订版</b> {@code knowledge_article_version} 不可变，每页至多 1 个
 *       {@code PUBLISHED}（I1）与至多 1 个活跃工作修订版（I2）；</li>
 *   <li>工作草稿的新增/编辑/提审/退回只写修订版及其章节，绝不调用
 *       {@code articleMapper.updateById()}，因此不递增 Lock Version（I8），
 *       {@code KnowledgeComparisonService} 不会误报 {@code 409 KNOWLEDGE_SOURCE_CHANGED}；</li>
 *   <li>发布（I5）与停用（I6）在行锁内按固定顺序更新，事件同事务追加。</li>
 * </ul>
 */
@Service
public class KnowledgeArticleApplicationService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeArticleApplicationService.class);

    private static final String STATUS_DRAFT = "DRAFT";
    private static final String STATUS_PUBLISHED = "PUBLISHED";
    private static final String STATUS_DISABLED = "DISABLED";

    private static final Set<String> PAGE_TYPES =
            Set.of("FAQ", "POLICY", "SOP", "TROUBLESHOOTING", "GLOSSARY");
    private static final String REJECT_DISCARDED = "DISCARDED_BY_MANAGER";
    private static final String REJECT_DISABLED = "ARTICLE_DISABLED";
    private static final int MAX_SLUG_LENGTH = 128;
    private static final int MAX_REJECT_REASON = 300;

    private final KnowledgeArticleRepository repository;
    private final KnowledgeArticleEventMapper eventMapper;
    private final KnowledgeRevisionRepository revisions;
    private final KnowledgeAudienceRepository audiences;
    private final KnowledgeLinkRepository links;
    private final KnowledgePageBootstrapService bootstrap;
    private final SectionSplitterService splitter;
    private final KnowledgeContentGuardService contentGuard;
    private final KnowledgeCitationVerifierService citationVerifier;
    private final KnowledgeReadAccessService readAccess;
    private final KnowledgeCurationJobRepository curationJobs;
    private final KnowledgeGapRepository gaps;
    private final AuditEventService auditEvents;

    @Autowired
    public KnowledgeArticleApplicationService(KnowledgeArticleRepository repository,
                                              KnowledgeArticleEventMapper eventMapper,
                                              KnowledgeRevisionRepository revisions,
                                              KnowledgeAudienceRepository audiences,
                                              KnowledgeLinkRepository links,
                                              KnowledgePageBootstrapService bootstrap,
                                              SectionSplitterService splitter,
                                              KnowledgeContentGuardService contentGuard,
                                              KnowledgeCitationVerifierService citationVerifier,
                                              KnowledgeReadAccessService readAccess,
                                              KnowledgeCurationJobRepository curationJobs,
                                              KnowledgeGapRepository gaps,
                                              AuditEventService auditEvents) {
        this.repository = repository;
        this.eventMapper = eventMapper;
        this.revisions = revisions;
        this.audiences = audiences;
        this.links = links;
        this.bootstrap = bootstrap;
        this.splitter = splitter;
        this.contentGuard = contentGuard;
        this.citationVerifier = citationVerifier;
        this.readAccess = readAccess;
        this.curationJobs = curationJobs;
        this.gaps = gaps;
        this.auditEvents = auditEvents;
    }

    /** 兼容既有单测的无缺口仓库构造器。 */
    public KnowledgeArticleApplicationService(KnowledgeArticleRepository repository,
                                              KnowledgeArticleEventMapper eventMapper,
                                              KnowledgeRevisionRepository revisions,
                                              KnowledgeAudienceRepository audiences,
                                              KnowledgeLinkRepository links,
                                              KnowledgePageBootstrapService bootstrap,
                                              SectionSplitterService splitter,
                                              KnowledgeContentGuardService contentGuard,
                                              KnowledgeCitationVerifierService citationVerifier,
                                              KnowledgeReadAccessService readAccess,
                                              KnowledgeCurationJobRepository curationJobs,
                                              AuditEventService auditEvents) {
        this(repository, eventMapper, revisions, audiences, links, bootstrap, splitter, contentGuard,
                citationVerifier, readAccess, curationJobs, null, auditEvents);
    }

    // =====================================================================
    // 写操作：创建 / 兼容编辑 / 发布 / 停用 / 待审微调 / 丢弃 / 批准 / 受众
    // =====================================================================

    /** 新建知识页（契约 createKnowledgeArticle，ROLE-001；初始 DRAFT + 修订版 1）。 */
    @Transactional
    public KnowledgeArticleResponse createKnowledgeArticle(KnowledgeArticleCreateRequest request) {
        TenantContext ctx = requireManager();
        UUID articleId = UUID.randomUUID();
        String title = request.title().trim();
        String content = request.content();
        String category = blankToNull(request.category());
        String pageType = validatePageType(request.pageType());
        List<KnowledgeAudienceRule> rules = request.audiences() == null || request.audiences().isEmpty()
                ? List.of(new KnowledgeAudienceRule(KnowledgeAudienceRule.STAFF, null))
                : normalizeAudienceRules(request.audiences());
        // I9：创建时直接向 OWNER 开放同样需要显式二次确认，避免绕过受众更新接口。
        if (rules.stream().anyMatch(rule -> KnowledgeAudienceRule.OWNER.equals(rule.audience()))
                && !request.ownerExposureConfirmed()) {
            throw new BusinessException("OWNER_EXPOSURE_CONFIRMATION_REQUIRED", HttpStatus.CONFLICT,
                    "向业主开放知识内容需要显式二次确认");
        }

        if (request.sourceGapId() != null) {
            if (gaps == null || gaps.findById(ctx.tenantId(), ctx.communityId(), request.sourceGapId()).isEmpty()) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "关联的知识缺口不存在");
            }
        }

        KnowledgeArticle article = new KnowledgeArticle();
        article.setId(articleId);
        article.setTenantId(ctx.tenantId());
        article.setCommunityId(ctx.communityId());
        article.setSlug(resolveSlug(request.slug(), articleId));
        article.setPageType(pageType);
        article.setTitle(title);
        article.setContent(content);
        article.setCategory(category);
        article.setStatus(STATUS_DRAFT);
        article.setVersion(0L);
        article.setCreatedBy(ctx.operatorId());
        article.setCreatedAt(Instant.now());
        article.setUpdatedBy(ctx.operatorId());
        article.setUpdatedAt(Instant.now());
        try {
            repository.insertArticle(article);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException("SLUG_CONFLICT", HttpStatus.CONFLICT, "页面标识已存在，请更换 slug");
        }

        bootstrap.initializeDraft(article, normalizeSummary(request.summary()),
                normalizeAliases(request.aliases()), rules, KnowledgeRevision.SOURCE_MANUAL,
                ctx.operatorId(), request.sourceGapId());
        if (rules.stream().anyMatch(rule -> KnowledgeAudienceRule.OWNER.equals(rule.audience()))) {
            auditAudience(articleId, "KNOWLEDGE_OWNER_EXPOSURE_GRANTED", List.of(), rules, "L2", null);
        }
        log.info("创建知识页 operatorId={} articleId={} slug={}", ctx.operatorId(), articleId, article.getSlug());
        return toResponse(article);
    }

    /**
     * 兼容编辑（契约 updateKnowledgeArticle，STATE-KB-001 状态转移表 p.114-129）。
     *
     * <p>草稿页：更新唯一 DRAFT 修订版并同步投影列；已发布/停用页：只创建或更新
     * 唯一 DRAFT 工作修订版，旧 PUBLISHED 修订版、页面 status、投影列与
     * Lock Version 全部保持不变；遇 {@code IN_REVIEW} 返回
     * {@code 409 WORKING_REVISION_IN_REVIEW}。</p>
     */
    @Transactional
    public KnowledgeArticleResponse updateKnowledgeArticle(UUID articleId,
                                                           KnowledgeArticleUpdateRequest request) {
        TenantContext ctx = requireManager();
        KnowledgeArticle article = lockArticle(articleId, "updateKnowledgeArticle");
        KnowledgeRevision working = revisions.findWorkingVersion(
                ctx.tenantId(), ctx.communityId(), articleId).orElse(null);
        if (working != null && KnowledgeRevision.STATUS_IN_REVIEW.equals(working.status())) {
            throw new BusinessException("WORKING_REVISION_IN_REVIEW", HttpStatus.CONFLICT,
                    "当前存在待审修订版，请先在待审修订版上编辑或退回");
        }

        String title = request.title().trim();
        String content = request.content();
        String category = blankToNull(request.category());
        String summary = normalizeSummary(request.summary());
        List<String> aliases = normalizeAliases(request.aliases());
        SectionSplitterService.SplitResult split = splitter.split(content);

        if (working == null) {
            KnowledgeRevision created = newRevision(article, revisions.maxVersionNo(
                            ctx.tenantId(), ctx.communityId(), articleId) + 1,
                    title, summary, aliases, category, content, split.h2Headings(), STATUS_DRAFT,
                    KnowledgeRevision.SOURCE_MANUAL, null, ctx.operatorId());
            revisions.insertVersion(created);
            revisions.insertSections(ctx.tenantId(), ctx.communityId(), created.id(), split.sections());
        } else {
            KnowledgeRevision updated = new KnowledgeRevision(working.id(), working.tenantId(),
                    working.communityId(), working.articleId(), working.versionNo(), title, summary,
                    aliases, category, content, split.h2Headings(), SectionSplitterService.sha256Hex(content),
                    working.status(), working.sourceKind(), working.parentVersionId(),
                    working.curationJobId(), working.sourceGapId(), working.reviewedBy(), working.reviewedAt(),
                    working.publishedBy(), working.publishedAt(), working.rejectReason(),
                    working.createdBy(), working.createdAt(), Instant.now());
            revisions.updateWorkingContent(updated);
            revisions.deleteSections(ctx.tenantId(), ctx.communityId(), working.id());
            revisions.insertSections(ctx.tenantId(), ctx.communityId(), working.id(), split.sections());
        }

        String pageType = validatePageType(request.pageType());
        if (pageType != null && !pageType.equals(article.getPageType())) {
            repository.updatePageType(ctx.tenantId(), ctx.communityId(), articleId, pageType, ctx.operatorId());
        }
        if (STATUS_DRAFT.equals(article.getStatus())) {
            repository.updateDraftProjection(ctx.tenantId(), ctx.communityId(), articleId,
                    title, content, category, ctx.operatorId());
        }
        log.info("编辑知识页 operatorId={} articleId={} status={} hasWorkingRevision={}",
                ctx.operatorId(), articleId, article.getStatus(), working != null);
        return toResponse(reload(ctx, articleId, article));
    }

    /**
     * 发布知识页（I5；STATE-KB-001）。
     *
     * <p>{@code DISABLED} 且无工作草稿时，在锁页事务内原子克隆最新 {@code SUPERSEDED}
     * 修订版为 {@code version_no + 1} 并发布（兼容 {@code STATE-KB-001} /
     * {@code TEST-SM-002}）；{@code PUBLISHED} 且无工作草稿返回
     * {@code 409 STATE_CONFLICT}；{@code IN_REVIEW} 只能经审核批准入口发布。</p>
     */
    @Transactional
    public KnowledgeArticleResponse publishKnowledgeArticle(UUID articleId) {
        TenantContext ctx = requireManager();
        KnowledgeArticle article = lockArticle(articleId, "publishKnowledgeArticle");
        String fromStatus = article.getStatus();
        KnowledgeRevision working = revisions.findWorkingVersion(
                ctx.tenantId(), ctx.communityId(), articleId).orElse(null);
        if (working == null) {
            if (!STATUS_DISABLED.equals(fromStatus)) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "当前状态无可发布的工作修订版");
            }
            working = cloneLatestSuperseded(article, ctx.operatorId());
        }
        if (KnowledgeRevision.STATUS_IN_REVIEW.equals(working.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "待审修订版必须通过审核批准入口发布");
        }
        if (!KnowledgeRevision.STATUS_DRAFT.equals(working.status()) || working.llmDraft()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "当前工作修订版不可直接发布");
        }
        KnowledgeArticle published = publishWorkingRevision(ctx, article, working, fromStatus);
        return toResponse(published);
    }

    /**
     * 停用知识页（I6）：锁页后先把当前 PUBLISHED 置 SUPERSEDED，再把并发活跃工作草稿
     * 置 {@code REJECTED(ARTICLE_DISABLED)}，最后清空 {@code published_version_id}
     * 并置 {@code DISABLED}（同语句满足 I3），递增 Lock Version 并写事件。
     */
    @Transactional
    public KnowledgeArticleResponse disableKnowledgeArticle(UUID articleId) {
        TenantContext ctx = requireManager();
        KnowledgeArticle article = lockArticle(articleId, "disableKnowledgeArticle");
        if (!STATUS_PUBLISHED.equals(article.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅已发布状态可停用");
        }
        KnowledgeRevision published = revisions.findPublishedVersion(
                        ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "已发布页缺少当前发布修订版"));
        revisions.updateStatus(ctx.tenantId(), ctx.communityId(), published.id(),
                KnowledgeRevision.STATUS_SUPERSEDED, ctx.operatorId(), null, null);
        revisions.findWorkingVersion(ctx.tenantId(), ctx.communityId(), articleId)
                .ifPresent(working -> revisions.updateStatus(ctx.tenantId(), ctx.communityId(),
                        working.id(), KnowledgeRevision.STATUS_REJECTED, ctx.operatorId(), null,
                        REJECT_DISABLED));
        repository.markDisabled(ctx.tenantId(), ctx.communityId(), articleId, ctx.operatorId());
        KnowledgeArticle updated = reload(ctx, articleId, article);
        insertEvent(ctx, updated, "DISABLED", STATUS_PUBLISHED);
        audit(articleId, "KNOWLEDGE_ARTICLE_DISABLED", STATUS_PUBLISHED, STATUS_DISABLED, "L2", null,
                Map.of("versionId", published.id().toString(), "revisionNo", published.versionNo()));
        log.info("停用知识页 operatorId={} articleId={}", ctx.operatorId(), articleId);
        return toResponse(updated);
    }

    /**
     * 查询当前工作修订版详情（契约 getKnowledgeWorkingRevision，仅 ROLE-001）。
     *
     * <p>只读返回正文、引用核验状态与 PII/动态事实告警，供审核页展示未落地引用的
     * 修正/删除与覆写入口；不改变修订版状态，不触发重新核验。无活跃工作修订版
     * （含从不存在或跨域页面）统一 404，不泄露差异。</p>
     */
    @Transactional(readOnly = true)
    public KnowledgeRevisionResponse getKnowledgeWorkingRevision(UUID articleId) {
        TenantContext ctx = requireManager();
        KnowledgeRevision working = revisions.findWorkingVersion(
                        ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "当前没有工作修订版"));
        List<KnowledgeCitation> citations = revisions.listCitations(
                ctx.tenantId(), ctx.communityId(), working.id());
        return toRevisionResponse(working, citations);
    }

    /**
     * 原地微调待审修订版（契约 editKnowledgeReviewRevision，仅 ROLE-001）。
     *
     * <p>保留 {@code IN_REVIEW} 与 {@code source_kind}，重跑确定性切分、引用落地核验
     * 与 PII/动态事实扫描。</p>
     */
    @Transactional
    public KnowledgeRevisionResponse editKnowledgeReviewRevision(
            UUID articleId, KnowledgeWorkingRevisionEditRequest request) {
        TenantContext ctx = requireManager();
        lockArticle(articleId, "editKnowledgeReviewRevision");
        KnowledgeRevision working = revisions.findWorkingVersion(
                        ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "当前没有待审修订版"));
        if (!KnowledgeRevision.STATUS_IN_REVIEW.equals(working.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅在待审状态的修订版可微调");
        }

        String content = request.contentMd();
        SectionSplitterService.SplitResult split = splitter.split(content);
        KnowledgeRevision updated = new KnowledgeRevision(working.id(), working.tenantId(),
                working.communityId(), working.articleId(), working.versionNo(),
                request.title().trim(), normalizeSummary(request.summary()),
                normalizeAliases(request.aliases()), blankToNull(request.category()), content,
                split.h2Headings(), SectionSplitterService.sha256Hex(content), working.status(),
                working.sourceKind(), working.parentVersionId(), working.curationJobId(),
                working.sourceGapId(), working.reviewedBy(), working.reviewedAt(), working.publishedBy(),
                working.publishedAt(), working.rejectReason(), working.createdBy(),
                working.createdAt(), Instant.now());
        revisions.updateWorkingContent(updated);
        revisions.deleteSections(ctx.tenantId(), ctx.communityId(), working.id());
        revisions.insertSections(ctx.tenantId(), ctx.communityId(), working.id(), split.sections());
        if (request.citations() != null) {
            replaceCitations(ctx, working.id(), request.citations());
        }
        List<KnowledgeCitation> citations = citationVerifier.verifyAll(
                ctx.tenantId(), ctx.communityId(), working.id());
        log.info("微调待审修订版 operatorId={} articleId={} versionId={}",
                ctx.operatorId(), articleId, working.id());
        return toRevisionResponse(updated, citations);
    }

    /**
     * 丢弃或退回活跃工作修订版（契约 discardKnowledgeWorkingRevision）。
     *
     * <p>从未发布页面的唯一草稿不可丢弃（防止 0 修订版孤儿页），返回
     * {@code 409 CANNOT_DISCARD_ONLY_DRAFT}；不改变 Lock Version。</p>
     */
    @Transactional
    public void discardKnowledgeWorkingRevision(UUID articleId, String reason) {
        TenantContext ctx = requireManager();
        KnowledgeArticle article = lockArticle(articleId, "discardKnowledgeWorkingRevision");
        KnowledgeRevision working = revisions.findWorkingVersion(
                        ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "当前没有可丢弃的工作修订版"));
        boolean neverPublished = STATUS_DRAFT.equals(article.getStatus())
                && article.getPublishedVersionId() == null
                && revisions.countVersions(ctx.tenantId(), ctx.communityId(), articleId) == 1;
        if (neverPublished) {
            throw new BusinessException("CANNOT_DISCARD_ONLY_DRAFT", HttpStatus.CONFLICT,
                    "从未发布的知识页不可丢弃唯一草稿");
        }
        String rejectReason = reason == null || reason.isBlank()
                ? REJECT_DISCARDED : truncate(reason.trim(), MAX_REJECT_REASON);
        revisions.updateStatus(ctx.tenantId(), ctx.communityId(), working.id(),
                KnowledgeRevision.STATUS_REJECTED, ctx.operatorId(), null, rejectReason);
        insertEvent(ctx, article, "DISCARDED", working.status(), KnowledgeRevision.STATUS_REJECTED);
        audit(articleId, "KNOWLEDGE_REVISION_DISCARDED", working.status(),
                KnowledgeRevision.STATUS_REJECTED, "L2", rejectReason,
                Map.of("versionId", working.id().toString(), "revisionNo", working.versionNo()));
        log.info("丢弃工作修订版 operatorId={} articleId={} versionId={}",
                ctx.operatorId(), articleId, working.id());
    }

    /**
     * 审核批准并发布待审修订版（契约 approveKnowledgeWorkingRevision，I5）。
     *
     * <p>存在 {@code verified = false} 引用且未显式覆写时返回
     * {@code 409 UNVERIFIED_CITATION}；显式覆写必须填写原因并写高风险审计。
     * 通过后按 I5 发布并把该页对端已发布的 {@code PROPOSED} 链接转 {@code ACTIVE}。</p>
     */
    @Transactional
    public KnowledgeArticleResponse approveKnowledgeWorkingRevision(
            UUID articleId, KnowledgeRevisionApproveRequest request) {
        TenantContext ctx = requireManager();
        KnowledgeArticle article = lockArticle(articleId, "approveKnowledgeWorkingRevision");
        KnowledgeRevision working = revisions.findWorkingVersion(
                        ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "当前没有待审修订版"));
        if (!KnowledgeRevision.STATUS_IN_REVIEW.equals(working.status())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "仅在待审状态的修订版可批准发布");
        }

        List<KnowledgeCitation> citations = citationVerifier.verifyAll(
                ctx.tenantId(), ctx.communityId(), working.id());
        List<KnowledgeCitation> unverified = citations.stream()
                .filter(citation -> !citation.verified())
                .toList();
        if (!unverified.isEmpty()) {
            if (request == null || !request.citationsOverridden()) {
                throw new BusinessException("UNVERIFIED_CITATION", HttpStatus.CONFLICT,
                        "存在未落地的来源引用，请修正或删除后再发布");
            }
            if (request.overrideReason() == null || request.overrideReason().isBlank()) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "覆写未落地引用必须填写原因");
            }
            audit(articleId, "KNOWLEDGE_CITATION_OVERRIDDEN", "IN_REVIEW", "IN_REVIEW", "L3",
                    request.overrideReason().trim(),
                    Map.of("unverifiedCitationCount", unverified.size()));
        }
        String fromStatus = article.getStatus();
        List<KnowledgeAudienceRule> rules = new ArrayList<>(
                audiences.list(ctx.tenantId(), ctx.communityId(), articleId));
        boolean suggestedOwner = working.curationJobId() != null
                && curationJobs.suggestedAudience(ctx.tenantId(), ctx.communityId(),
                        working.curationJobId(), working.id())
                        .filter(KnowledgeAudienceRule.OWNER::equals).isPresent();
        boolean hasOwner = rules.stream()
                .anyMatch(rule -> KnowledgeAudienceRule.OWNER.equals(rule.audience()));
        if (suggestedOwner && !hasOwner) {
            if (request == null || !request.ownerExposureConfirmed()) {
                throw new BusinessException("OWNER_EXPOSURE_CONFIRMATION_REQUIRED", HttpStatus.CONFLICT,
                        "提案建议向业主开放，批准前需要显式二次确认");
            }
            List<KnowledgeAudienceRule> after = new ArrayList<>(rules);
            after.add(new KnowledgeAudienceRule(KnowledgeAudienceRule.OWNER, null));
            audiences.replace(ctx.tenantId(), ctx.communityId(), articleId, after);
            auditAudience(articleId, "KNOWLEDGE_OWNER_EXPOSURE_GRANTED", rules, after, "L2", null);
            rules = after;
        }
        boolean ownerExposed = rules.stream()
                .anyMatch(rule -> KnowledgeAudienceRule.OWNER.equals(rule.audience()));
        boolean firstOwnerExposure = ownerExposed && !STATUS_PUBLISHED.equals(fromStatus);
        if (firstOwnerExposure && (request == null || !request.ownerExposureConfirmed())) {
            throw new BusinessException("OWNER_EXPOSURE_CONFIRMATION_REQUIRED", HttpStatus.CONFLICT,
                    "首次向业主开放知识内容需要显式二次确认");
        }
        if (ownerExposed && request != null && request.ownerExposureConfirmed()) {
            audit(articleId, "KNOWLEDGE_OWNER_EXPOSURE_CONFIRMED", fromStatus, STATUS_PUBLISHED,
                    "L2", null, Map.of("audiences", describeRules(rules)));
        }

        KnowledgeArticle published = publishWorkingRevision(ctx, article, working, fromStatus);
        return toResponse(published);
    }

    /**
     * 更新受众与角色白名单（契约 updateKnowledgeArticleAudiences，I9）。
     *
     * <p>向 {@code OWNER} 开放或放宽 {@code STAFF.allowedRoles} 必须显式确认，
     * 否则返回 409；成功时强制写入含 {@code before/after} 差量的审计事件。</p>
     */
    @Transactional
    public KnowledgeArticleResponse updateKnowledgeArticleAudiences(
            UUID articleId, KnowledgeAudienceUpdateRequest request) {
        TenantContext ctx = requireManager();
        KnowledgeArticle article = lockArticle(articleId, "updateKnowledgeArticleAudiences");
        List<KnowledgeAudienceRule> before = audiences.list(ctx.tenantId(), ctx.communityId(), articleId);
        List<KnowledgeAudienceRule> after = normalizeAudienceRules(request.audiences());

        boolean broadened = after.stream().anyMatch(rule -> rule.broaderThan(
                before.stream().filter(existing -> existing.audience().equals(rule.audience()))
                        .findFirst().orElse(null)));
        if (broadened && !request.ownerExposureConfirmed()) {
            throw new BusinessException("OWNER_EXPOSURE_CONFIRMATION_REQUIRED", HttpStatus.CONFLICT,
                    "向业主开放或放宽角色需要显式二次确认");
        }
        boolean changed = !sameAudienceRules(before, after);
        if (changed) {
            audiences.replace(ctx.tenantId(), ctx.communityId(), articleId, after);
            repository.touchMetadata(ctx.tenantId(), ctx.communityId(), articleId, ctx.operatorId());
            auditAudience(articleId, "KNOWLEDGE_AUDIENCE_UPDATED", before, after, "L2", null);
        }
        log.info("更新知识页受众 operatorId={} articleId={} broadened={} changed={}",
                ctx.operatorId(), articleId, broadened, changed);
        return toResponse(reload(ctx, articleId, article));
    }

    // =====================================================================
    // 读操作：详情 / 管理列表（按库内活角色收窄）
    // =====================================================================

    /** 知识页详情（契约 getKnowledgeArticle）；无权或草稿对 ROLE-002/003 返回 404。 */
    @Transactional(readOnly = true)
    public KnowledgeArticleResponse getKnowledgeArticle(UUID articleId) {
        KnowledgeReadAccessService.ReadAccess access = readAccess.resolve();
        TenantContext ctx = access.context();
        KnowledgeArticle article = repository.findArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> notFound(ctx, articleId, "getKnowledgeArticle"));
        if (!access.manager()) {
            boolean published = STATUS_PUBLISHED.equals(article.getStatus());
            boolean visible = published && readAccess.canView(access,
                    audiences.list(ctx.tenantId(), ctx.communityId(), articleId));
            if (!visible) {
                throw notFound(ctx, articleId, "getKnowledgeArticle");
            }
        }
        return toResponse(article, access.manager());
    }

    /**
     * 知识页分页列表（契约 listKnowledgeArticles）。
     *
     * <p>ROLE-001 可见本小区全部状态与受众；ROLE-002/003 按库内活角色并集仅见
     * 授权 {@code PUBLISHED} 页，{@code ?status=DRAFT|DISABLED} 返回 200 空列表。
     * count 与 page 共用同一过滤谓词，只读 REPEATABLE_READ 快照。</p>
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public KnowledgeArticlePage listKnowledgeArticles(String status, String keyword, String category,
                                                      String audience, String pageType, String revisionStatus,
                                                      String offsetParam, String limitParam) {
        KnowledgeReadAccessService.ReadAccess access = readAccess.resolve();
        TenantContext ctx = access.context();
        long offset = parseOffset(offsetParam);
        int limit = parseLimit(limitParam);
        String validatedStatus = validateStatus(status);
        String validatedCategory = validateCategory(category);
        String validatedAudience = validateAudience(audience);
        String validatedPageType = validatePageTypeParam(pageType);
        String validatedRevisionStatus = validateRevisionStatus(revisionStatus);
        String normalizedKeyword = normalizeKeyword(keyword);

        if (!readAccess.canQueryStatus(access, validatedStatus)) {
            return new KnowledgeArticlePage(offset, limit, 0, List.of());
        }
        // 工作修订版（DRAFT/IN_REVIEW）仅经理可见；非经理按修订版状态筛选一律空结果，避免泄露草稿状态
        if (!access.manager() && validatedRevisionStatus != null
                && !STATUS_PUBLISHED.equals(validatedRevisionStatus)) {
            return new KnowledgeArticlePage(offset, limit, 0, List.of());
        }
        String effectiveStatus = access.manager() ? validatedStatus : STATUS_PUBLISHED;

        long total = repository.countArticles(ctx.tenantId(), ctx.communityId(), effectiveStatus,
                normalizedKeyword, validatedCategory, validatedAudience, validatedPageType,
                validatedRevisionStatus, access.visibilityAudiencesCsv(), access.visibilityRolesCsv());
        List<KnowledgeArticle> articles = repository.listArticles(ctx.tenantId(), ctx.communityId(),
                effectiveStatus, normalizedKeyword, validatedCategory, validatedAudience,
                validatedPageType, validatedRevisionStatus, access.visibilityAudiencesCsv(),
                access.visibilityRolesCsv(), offset, limit);
        if (articles.isEmpty()) {
            return new KnowledgeArticlePage(offset, limit, total, List.of());
        }
        Map<UUID, List<KnowledgeAudienceRule>> rulesByArticle = audiences.listByArticleIds(
                ctx.tenantId(), ctx.communityId(),
                articles.stream().map(KnowledgeArticle::getId).toList());
        Map<UUID, KnowledgeRevisionSummary> publishedByArticle = new LinkedHashMap<>();
        Map<UUID, KnowledgeRevisionSummary> workingByArticle = new LinkedHashMap<>();
        Map<UUID, KnowledgeRevisionSummary> latestByArticle = new LinkedHashMap<>();
        for (KnowledgeRevisionSummary summary : revisions.listRevisionSummaries(
                ctx.tenantId(), ctx.communityId(),
                articles.stream().map(KnowledgeArticle::getId).toList())) {
            if (summary.published()) {
                publishedByArticle.put(summary.articleId(), summary);
            } else if (KnowledgeRevision.STATUS_DRAFT.equals(summary.status())
                    || KnowledgeRevision.STATUS_IN_REVIEW.equals(summary.status())) {
                workingByArticle.put(summary.articleId(), summary);
            }
            if (!KnowledgeRevision.STATUS_DRAFT.equals(summary.status())
                    && !KnowledgeRevision.STATUS_IN_REVIEW.equals(summary.status())
                    && !KnowledgeRevision.STATUS_REJECTED.equals(summary.status())) {
                latestByArticle.merge(summary.articleId(), summary,
                        (existing, candidate) -> candidate.versionNo() > existing.versionNo()
                                ? candidate : existing);
            }
        }
        List<KnowledgeArticleResponse> items = articles.stream()
                .map(article -> toResponse(article,
                        rulesByArticle.getOrDefault(article.getId(), List.of()),
                        publishedByArticle.get(article.getId()),
                        workingByArticle.get(article.getId()),
                        latestByArticle.get(article.getId()),
                        access.manager()))
                .toList();
        return new KnowledgeArticlePage(offset, limit, total, items);
    }

    // =====================================================================
    // 内部辅助：发布 / 克隆 / 响应装配
    // =====================================================================

    /** I5 固定事务顺序：旧 PUBLISHED → SUPERSEDED → 新修订版 → PUBLISHED → 页面投影 → 事件/链接。 */
    private KnowledgeArticle publishWorkingRevision(TenantContext ctx, KnowledgeArticle article,
                                                    KnowledgeRevision working, String fromStatus) {
        KnowledgeRevision currentPublished = revisions.findPublishedVersion(
                ctx.tenantId(), ctx.communityId(), article.getId()).orElse(null);
        if (currentPublished != null) {
            revisions.updateStatus(ctx.tenantId(), ctx.communityId(), currentPublished.id(),
                    KnowledgeRevision.STATUS_SUPERSEDED, ctx.operatorId(), null, null);
        }
        revisions.updateStatus(ctx.tenantId(), ctx.communityId(), working.id(),
                KnowledgeRevision.STATUS_PUBLISHED, ctx.operatorId(), ctx.operatorId(), null);
        repository.markPublished(ctx.tenantId(), ctx.communityId(), article.getId(), working.id(),
                working.title(), working.contentMd(), working.category(),
                article.getPageType(), ctx.operatorId());
        KnowledgeArticle updated = reload(ctx, article.getId(), article);
        insertEvent(ctx, updated, "PUBLISHED", fromStatus);
        audit(article.getId(), "KNOWLEDGE_ARTICLE_PUBLISHED", fromStatus, STATUS_PUBLISHED, "L2", null,
                Map.of("versionId", working.id().toString(), "revisionNo", working.versionNo()));
        links.activateProposedLinks(ctx.tenantId(), ctx.communityId(), article.getId());
        resolveLinkedOpenGaps(ctx, article.getId(), working);
        log.info("发布知识页 operatorId={} articleId={} versionId={}",
                ctx.operatorId(), article.getId(), working.id());
        return updated;
    }

    /** Phase 2（Q10/Q13）：发布成功同事务将 GAP_TO_FAQ 或手工 sourceGapId 关联的 OPEN 缺口置 RESOLVED。 */
    private void resolveLinkedOpenGaps(TenantContext ctx, UUID articleId, KnowledgeRevision published) {
        if (gaps == null) {
            return;
        }
        Set<UUID> candidateGapIds = new LinkedHashSet<>();
        if (published.sourceGapId() != null) {
            candidateGapIds.add(published.sourceGapId());
        }
        if (published.curationJobId() != null) {
            candidateGapIds.addAll(gaps.findGapIdsByCurationJob(
                    ctx.tenantId(), ctx.communityId(), published.curationJobId()));
        }
        if (candidateGapIds.isEmpty()) {
            return;
        }
        List<UUID> resolved = gaps.resolveOpenByIds(
                ctx.tenantId(), ctx.communityId(), candidateGapIds, articleId);
        if (!resolved.isEmpty()) {
            audit(articleId, "KNOWLEDGE_GAPS_AUTO_RESOLVED", "OPEN", "RESOLVED", "L2", null,
                    Map.of("versionId", published.id().toString(),
                            "resolvedGapIds", resolved.stream().map(UUID::toString).toList()));
        }
    }

    /** 写操作后重新读取当前行（同一事务可见），保证响应带上新的 Lock Version。 */
    private KnowledgeArticle reload(TenantContext ctx, UUID articleId, KnowledgeArticle fallback) {
        return repository.findArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElse(fallback);
    }

    /** {@code DISABLED} 无草稿重发：原子克隆最新 SUPERSEDED 修订版（含章节与引用）为下一版。 */
    private KnowledgeRevision cloneLatestSuperseded(KnowledgeArticle article, UUID operatorId) {
        TenantContext ctx = requireContext();
        KnowledgeRevision latest = revisions.findLatestSuperseded(
                        ctx.tenantId(), ctx.communityId(), article.getId())
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "没有可恢复的历史修订版"));
        int nextVersionNo = revisions.maxVersionNo(ctx.tenantId(), ctx.communityId(), article.getId()) + 1;
        Instant now = Instant.now();
        KnowledgeRevision clone = new KnowledgeRevision(UUID.randomUUID(), ctx.tenantId(),
                ctx.communityId(), article.getId(), nextVersionNo, latest.title(), latest.summary(),
                latest.aliases(), latest.category(), latest.contentMd(), latest.headings(),
                latest.contentHash(), KnowledgeRevision.STATUS_DRAFT,
                KnowledgeRevision.SOURCE_MANUAL, latest.id(), null, null, null, null, null, null,
                operatorId, now, now);
        revisions.insertVersion(clone);
        Map<String, UUID> sectionIds = revisions.copySections(ctx.tenantId(), ctx.communityId(),
                latest.id(), clone.id());
        revisions.copyCitations(ctx.tenantId(), ctx.communityId(), latest.id(), clone.id(), sectionIds);
        log.info("克隆历史修订版重发 articleId={} fromVersion={} toVersion={}",
                article.getId(), latest.id(), clone.id());
        return clone;
    }

    private KnowledgeRevision newRevision(KnowledgeArticle article, int versionNo, String title,
                                          String summary, List<String> aliases, String category,
                                          String content, List<String> headings, String status,
                                          String sourceKind, UUID parentVersionId, UUID operatorId) {
        Instant now = Instant.now();
        return new KnowledgeRevision(UUID.randomUUID(), article.getTenantId(), article.getCommunityId(),
                article.getId(), versionNo, title, summary, aliases, category, content, headings,
                SectionSplitterService.sha256Hex(content), status, sourceKind, parentVersionId, null,
                null, null, null, null, null, operatorId, now, now);
    }

    private KnowledgeArticleResponse toResponse(KnowledgeArticle article) {
        return toResponse(article, true);
    }

    private KnowledgeArticleResponse toResponse(KnowledgeArticle article, boolean includeWorkingMetadata) {
        TenantContext ctx = requireContext();
        List<KnowledgeAudienceRule> rules = audiences.list(ctx.tenantId(), ctx.communityId(), article.getId());
        List<KnowledgeRevisionSummary> summaries = revisions.listRevisionSummaries(
                ctx.tenantId(), ctx.communityId(), List.of(article.getId()));
        KnowledgeRevisionSummary published = summaries.stream()
                .filter(KnowledgeRevisionSummary::published).findFirst().orElse(null);
        // DISABLED 的可见摘要只取仍可代表对外内容的修订版；停用时被置 REJECTED 的并发草稿不得混入。
        KnowledgeRevisionSummary latest = summaries.stream()
                .filter(summary -> !KnowledgeRevision.STATUS_DRAFT.equals(summary.status())
                        && !KnowledgeRevision.STATUS_IN_REVIEW.equals(summary.status())
                        && !KnowledgeRevision.STATUS_REJECTED.equals(summary.status()))
                .max(java.util.Comparator.comparingInt(KnowledgeRevisionSummary::versionNo))
                .orElse(null);
        KnowledgeRevisionSummary working = revisions.findWorkingVersion(
                        ctx.tenantId(), ctx.communityId(), article.getId())
                .map(revision -> new KnowledgeRevisionSummary(revision.articleId(), revision.id(),
                        revision.versionNo(), revision.status(), revision.summary(),
                        revision.aliases(), false))
                .orElse(null);
        return toResponse(article, rules, published, working, latest, includeWorkingMetadata);
    }

    private KnowledgeArticleResponse toResponse(KnowledgeArticle article,
                                                List<KnowledgeAudienceRule> rules,
                                                KnowledgeRevisionSummary published,
                                                KnowledgeRevisionSummary working,
                                                KnowledgeRevisionSummary latest,
                                                boolean includeWorkingMetadata) {
        // 摘要/别名取“对外可见修订版”：已发布页取 PUBLISHED；纯草稿页取工作草稿；
        // DISABLED 无发布修订版时取最近一次修订版（停用前内容），避免编辑回填丢字段。
        KnowledgeRevisionSummary visible = published != null
                ? published
                : (STATUS_DRAFT.equals(article.getStatus()) ? working
                        : (STATUS_DISABLED.equals(article.getStatus()) ? latest : null));
        return new KnowledgeArticleResponse(
                article.getId(),
                article.getSlug(),
                article.getPageType(),
                article.getTitle(),
                visible == null ? null : visible.summary(),
                visible == null ? List.of() : visible.aliases(),
                article.getContent(),
                article.getCategory(),
                article.getStatus(),
                article.getVersion(),
                article.getPublishedVersionId(),
                !includeWorkingMetadata || working == null ? null : working.id(),
                !includeWorkingMetadata || working == null ? null : working.status(),
                rules,
                article.getPublishedAt(),
                article.getPublishedBy(),
                article.getCreatedAt());
    }

    /**
     * 审核微调引用：提供列表即整体替换。只允许修改既有引用的 quote/locator，
     * 未列出的引用删除；来源类型与 sourceRefId 不可由客户端改写。
     */
    private void replaceCitations(TenantContext ctx, UUID versionId,
                                  List<KnowledgeCitationEditRequest> edits) {
        Map<UUID, KnowledgeCitation> existing = new LinkedHashMap<>();
        for (KnowledgeCitation citation : revisions.listCitations(ctx.tenantId(), ctx.communityId(), versionId)) {
            existing.put(citation.id(), citation);
        }
        Set<UUID> retained = new LinkedHashSet<>();
        for (KnowledgeCitationEditRequest edit : edits) {
            if (edit == null || edit.id() == null || !existing.containsKey(edit.id())
                    || !retained.add(edit.id())) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                        "引用不存在或重复");
            }
            revisions.updateCitationContent(ctx.tenantId(), ctx.communityId(), edit.id(),
                    edit.quote(), edit.locator());
        }
        for (UUID citationId : existing.keySet()) {
            if (!retained.contains(citationId)) {
                revisions.deleteCitation(ctx.tenantId(), ctx.communityId(), citationId);
            }
        }
    }

    private KnowledgeRevisionResponse toRevisionResponse(KnowledgeRevision revision,
                                                        List<KnowledgeCitation> citations) {        KnowledgeContentGuardService.Warnings warnings = contentGuard.scan(revision.contentMd());
        List<KnowledgeCitationResponse> citationResponses = citations.stream()
                .map(citation -> new KnowledgeCitationResponse(citation.id(), citation.sectionId(),
                        citation.sourceType(), citation.sourceRefText(), citation.locator(),
                        citation.quote(), citation.verified(), citation.sourceArchived()))
                .toList();
        return new KnowledgeRevisionResponse(revision.id(), revision.articleId(), revision.versionNo(),
                revision.title(), revision.summary(), revision.aliases(), revision.category(),
                revision.contentMd(), revision.status(), revision.sourceKind(), citationResponses,
                warnings.piiWarnings(), warnings.dynamicFactWarnings(), revision.createdAt());
    }

    // =====================================================================
    // 内部辅助：审计 / 上下文 / 校验
    // =====================================================================

    private void auditAudience(UUID articleId, String action, List<KnowledgeAudienceRule> before,
                               List<KnowledgeAudienceRule> after, String riskLevel, String reason) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("before", describeRules(before));
        context.put("after", describeRules(after));
        audit(articleId, action, null, null, riskLevel, reason, context);
    }

    private void audit(UUID articleId, String action, String fromState, String toState,
                       String riskLevel, String reason, Map<String, Object> context) {
        TenantContext ctx = requireContext();
        auditEvents.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(),
                Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                ctx.operatorId(), null, null, action, riskLevel, "knowledge_article", articleId,
                fromState, toState, AuditEventService.RESULT_SUCCESS, reason, null, context));
    }

    /** 受众集合是否等价（audience → 角色集合），避免无变更写入与审计噪音。 */
    private static boolean sameAudienceRules(List<KnowledgeAudienceRule> before,
                                             List<KnowledgeAudienceRule> after) {
        if (before.size() != after.size()) {
            return false;
        }
        for (KnowledgeAudienceRule rule : after) {
            KnowledgeAudienceRule existing = before.stream()
                    .filter(candidate -> candidate.audience().equals(rule.audience()))
                    .findFirst().orElse(null);
            if (existing == null) {
                return false;
            }
            Set<String> existingRoles = Set.copyOf(
                    existing.allowedRoles() == null ? List.of() : existing.allowedRoles());
            Set<String> newRoles = Set.copyOf(
                    rule.allowedRoles() == null ? List.of() : rule.allowedRoles());
            if (!existingRoles.equals(newRoles)) {
                return false;
            }
        }
        return true;
    }

    private static List<Map<String, Object>> describeRules(List<KnowledgeAudienceRule> rules) {
        List<Map<String, Object>> described = new ArrayList<>();
        for (KnowledgeAudienceRule rule : rules) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("audience", rule.audience());
            item.put("allowedRoles", rule.allowedRoles() == null ? List.of() : rule.allowedRoles());
            described.add(item);
        }
        return described;
    }

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    /** 写操作要求库内活角色仍含 ROLE-001（会话角色之外的第二道校验）。 */
    private TenantContext requireManager() {
        KnowledgeReadAccessService.ReadAccess access = readAccess.resolve();
        if (!access.manager()) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅物业经理可维护知识库");
        }
        return access.context();
    }

    private KnowledgeArticle lockArticle(UUID articleId, String action) {
        TenantContext ctx = requireContext();
        return repository.lockArticleInScope(ctx.tenantId(), ctx.communityId(), articleId)
                .orElseThrow(() -> notFound(ctx, articleId, action));
    }

    private BusinessException notFound(TenantContext ctx, UUID articleId, String action) {
        log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                ctx.operatorId(), "knowledge_article", articleId, action);
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "知识条目不存在");
    }

    private void insertEvent(TenantContext ctx, KnowledgeArticle article, String action, String fromStatus) {
        insertEvent(ctx, article, action, fromStatus, action);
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

    // ---------- 参数校验（契约 listKnowledgeArticles / P018 扩展） ----------

    private long parseOffset(String raw) {
        if (raw == null) {
            return 0L;
        }
        try {
            long value = Long.parseLong(raw);
            if (value < 0) {
                throw validationFailed();
            }
            return value;
        } catch (NumberFormatException ex) {
            throw validationFailed();
        }
    }

    private int parseLimit(String raw) {
        if (raw == null) {
            return 20;
        }
        try {
            int value = Integer.parseInt(raw);
            if (value < 1 || value > 100) {
                throw validationFailed();
            }
            return value;
        } catch (NumberFormatException ex) {
            throw validationFailed();
        }
    }

    private String validateStatus(String raw) {
        if (raw == null) {
            return null;
        }
        if (STATUS_DRAFT.equals(raw) || STATUS_PUBLISHED.equals(raw) || STATUS_DISABLED.equals(raw)) {
            return raw;
        }
        throw validationFailed();
    }

    private String validateCategory(String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.length() > 64) {
            throw validationFailed();
        }
        return raw;
    }

    private String validateAudience(String raw) {
        if (raw == null) {
            return null;
        }
        if (!KnowledgeAudienceRule.KNOWN_AUDIENCES.contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private String validateRevisionStatus(String raw) {
        if (raw == null) {
            return null;
        }
        if (!Set.of(KnowledgeRevision.STATUS_DRAFT, KnowledgeRevision.STATUS_IN_REVIEW,
                KnowledgeRevision.STATUS_PUBLISHED).contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private String validatePageTypeParam(String raw) {
        if (raw == null) {
            return null;
        }
        if (!PAGE_TYPES.contains(raw)) {
            throw validationFailed();
        }
        return raw;
    }

    private String normalizeKeyword(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private BusinessException validationFailed() {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "知识列表查询参数无效");
    }

    private String validatePageType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!PAGE_TYPES.contains(normalized)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "知识页类型无效");
        }
        return normalized;
    }

    private List<KnowledgeAudienceRule> normalizeAudienceRules(List<KnowledgeAudienceRuleRequest> rules) {
        if (rules == null || rules.isEmpty()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "至少需要一个受众");
        }
        Map<String, KnowledgeAudienceRule> deduped = new LinkedHashMap<>();
        for (KnowledgeAudienceRuleRequest rule : rules) {
            if (rule == null || rule.audience() == null) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众规则无效");
            }
            if (deduped.putIfAbsent(rule.audience(), toAudienceRule(rule)) != null) {
                throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众不可重复");
            }
        }
        return List.copyOf(deduped.values());
    }

    /** 入参 DTO → 领域值对象；跨字段规则（仅 STAFF 可配置角色）在此映射为安全 400。 */
    private KnowledgeAudienceRule toAudienceRule(KnowledgeAudienceRuleRequest rule) {
        if (!KnowledgeAudienceRule.STAFF.equals(rule.audience())
                && rule.allowedRoles() != null && !rule.allowedRoles().isEmpty()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "仅 STAFF 受众可配置角色");
        }
        try {
            return new KnowledgeAudienceRule(rule.audience(), rule.allowedRoles());
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众规则无效");
        }
    }

    private String normalizeSummary(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private List<String> normalizeAliases(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> deduped = new LinkedHashSet<>();
        for (String alias : raw) {
            if (alias != null && !alias.isBlank()) {
                deduped.add(alias.trim());
            }
        }
        return List.copyOf(deduped);
    }

    /**
     * 页面标识：显式 slug 规范化后校验；未提供时生成确定性 {@code page-<uuid 前 12 位>}，
     * 与 V49 存量回填规则一致。
     */
    private String resolveSlug(String raw, UUID articleId) {
        if (raw == null || raw.isBlank()) {
            return "page-" + articleId.toString().replace("-", "").substring(0, 12);
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[\\s_]+", "-")
                .replaceAll("[^a-z0-9-]", "")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-+|-+$", "");
        if (normalized.isEmpty() || normalized.length() > MAX_SLUG_LENGTH) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "页面标识无效");
        }
        return normalized;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
