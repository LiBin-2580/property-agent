package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.api.KnowledgeWikiService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.knowledge.domain.KnowledgeCitation;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository.SourceDocument;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeCurationJobRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeCurationJobRepository.JobRow;
import com.propertyagent.server.knowledge.repository.KnowledgeLinkRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeAudienceRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 策展后台 Worker（P018 §6.2，ADR-025）。
 *
 * <p>90 秒可续约租约抢占 QUEUED 作业；派发前二次校验外发开关；来源文本
 * 8,000～12,000 字确定性分块后逐块调用 serviceAuth {@code curate-chunk}。
 * 全部分块成功后，在单一数据库事务内写入全部 {@code IN_REVIEW} 修订版、
 * 章节、受众、引用与 {@code PROPOSED} 链接；任一分块失败整作业 FAILED，
 * 零孤儿草稿。</p>
 */
@Component
public class KnowledgeCurationWorker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeCurationWorker.class);

    private static final int MAX_PAGES = 20;
    private static final int MAX_SECTIONS = 200;
    private static final int MAX_WIKI_PAGES = 150;

    private final KnowledgeCurationJobRepository jobs;
    private final DocumentImportCredentialRepository sources;
    private final KnowledgeArticleRepository articles;
    private final KnowledgeRevisionRepository revisions;
    private final KnowledgeAudienceRepository audiences;
    private final KnowledgeLinkRepository links;
    private final KnowledgeOutboundSettingsRepository outbound;
    private final KnowledgeCitationVerifierService citationVerifier;
    private final KnowledgeContentGuardService contentGuard;
    private final SectionSplitterService splitter;
    private final KnowledgeWikiService wiki;
    private final KnowledgeCurationRuntimeClient runtime;
    private final DocumentImportDatabaseTransactions transactions;
    private final ObjectMapper json;

    public KnowledgeCurationWorker(KnowledgeCurationJobRepository jobs,
                                   DocumentImportCredentialRepository sources,
                                   KnowledgeArticleRepository articles,
                                   KnowledgeRevisionRepository revisions,
                                   KnowledgeAudienceRepository audiences,
                                   KnowledgeLinkRepository links,
                                   KnowledgeOutboundSettingsRepository outbound,
                                   KnowledgeCitationVerifierService citationVerifier,
                                   KnowledgeContentGuardService contentGuard,
                                   SectionSplitterService splitter,
                                   KnowledgeWikiService wiki,
                                   KnowledgeCurationRuntimeClient runtime,
                                   DocumentImportDatabaseTransactions transactions,
                                   ObjectMapper json) {
        this.jobs = jobs;
        this.sources = sources;
        this.articles = articles;
        this.revisions = revisions;
        this.audiences = audiences;
        this.links = links;
        this.outbound = outbound;
        this.citationVerifier = citationVerifier;
        this.contentGuard = contentGuard;
        this.splitter = splitter;
        this.wiki = wiki;
        this.runtime = runtime;
        this.transactions = transactions;
        this.json = json;
    }

    /** 处理一条 QUEUED 作业；无作业返回 false。 */
    public boolean processOne(TenantContext scope) {
        UUID claimToken = UUID.randomUUID();
        JobRow job = transactions.run(scope,
                () -> jobs.claimNext(scope.tenantId(), scope.communityId(), claimToken).orElse(null));
        if (job == null) {
            return false;
        }
        try {
            execute(scope, job, claimToken);
        } catch (KnowledgeCurationRuntimeClient.KnowledgeCurationException failure) {
            fail(scope, job, claimToken, failure.errorCode());
        } catch (KnowledgeCurationDraftParser.CurationDraftException failure) {
            fail(scope, job, claimToken, "INVALID_MODEL_OUTPUT");
        } catch (BusinessException failure) {
            log.error("ops_alert event=knowledge_curation status=failed jobId={} code={}",
                    job.id(), failure.getCode());
            fail(scope, job, claimToken, failure.getCode());
        } catch (RuntimeException failure) {
            log.error("ops_alert event=knowledge_curation status=failed jobId={} failureType={}",
                    job.id(), failure.getClass().getSimpleName());
            fail(scope, job, claimToken, "CURATION_FAILED");
        }
        return true;
    }

    /** 过期租约只能安全标失败，绝不重复派发。 */
    public int expireLeases(TenantContext scope) {
        return transactions.run(scope,
                () -> jobs.expireLeases(scope.tenantId(), scope.communityId()));
    }

    private void execute(TenantContext scope, JobRow job, UUID claimToken) {
        if (!curationOutboundEnabled(scope)) {
            throw new KnowledgeCurationRuntimeClient.KnowledgeCurationException("EXTERNAL_SEND_DISABLED");
        }
        SourceDocument source = transactions.run(scope,
                () -> sources.findSourceDocument(scope.tenantId(), scope.communityId(), job.sourceId())
                        .orElse(null));
        if (source == null || source.extractedText() == null || source.extractedText().isBlank()) {
            throw new KnowledgeCurationRuntimeClient.KnowledgeCurationException(
                    "CURATION_SOURCE_UNAVAILABLE");
        }
        List<String> chunks = KnowledgeCurationChunker.chunk(source.extractedText());
        if (chunks.isEmpty()) {
            throw new KnowledgeCurationRuntimeClient.KnowledgeCurationException(
                    "CURATION_SOURCE_UNAVAILABLE");
        }
        WikiScope wikiScope = WikiScope.internalStaff(scope.tenantId(), scope.communityId(),
                Set.of("ROLE-001"));
        List<KnowledgeWikiService.WikiIndexPage> wikiPages = wikiPages(wikiScope);
        Set<UUID> wikiPageIds = new HashSet<>();
        for (KnowledgeWikiService.WikiIndexPage page : wikiPages) {
            wikiPageIds.add(page.pageId());
        }
        UUID forcedTargetArticleId = extractTargetArticleId(job);
        if (forcedTargetArticleId != null) {
            wikiPageIds.add(forcedTargetArticleId);
        }
        List<KnowledgeCurationRuntimeClient.WikiIndexPagePayload> indexPayload =
                wikiPages.stream().map(KnowledgeCurationWorker::payload).toList();

        List<KnowledgeCurationDraft.Proposal> proposals = new ArrayList<>();
        Set<String> usedSlugs = new LinkedHashSet<>();
        String modelId = "";
        String promptVersion = "";
        for (int index = 0; index < chunks.size(); index++) {
            if (!renew(scope, job, claimToken)) {
                throw new KnowledgeCurationRuntimeClient.KnowledgeCurationException("CURATION_LEASE_LOST");
            }
            if (!curationOutboundEnabled(scope)) {
                throw new KnowledgeCurationRuntimeClient.KnowledgeCurationException(
                        "EXTERNAL_SEND_DISABLED");
            }
            var response = runtime.curateChunk(new KnowledgeCurationRuntimeClient.CurateChunkRequest(
                    job.id(), job.jobType(), index, chunks.size(), chunks.get(index), indexPayload,
                    List.copyOf(usedSlugs)));
            KnowledgeCurationDraft.Draft draft = KnowledgeCurationDraftParser.parse(response.root(),
                    wikiPageIds);
            if (draft.modelId().isBlank() || draft.promptVersion().isBlank()) {
                throw new KnowledgeCurationDraftParser.CurationDraftException("modelId/promptVersion 不能为空");
            }
            modelId = draft.modelId();
            promptVersion = draft.promptVersion();
            for (KnowledgeCurationDraft.Proposal proposal : draft.proposals()) {
                proposals.add(proposal);
                usedSlugs.add(proposal.slug());
            }
        }
        persist(scope, job, claimToken, proposals, modelId, promptVersion);
    }

    private void persist(TenantContext scope, JobRow job, UUID claimToken,
                         List<KnowledgeCurationDraft.Proposal> proposals,
                         String modelId, String promptVersion) {
        transactions.runWithTimeout(scope, 30, () -> {
            List<Map<String, Object>> items = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            Map<String, UUID> articleBySlug = new HashMap<>();
            Set<String> persistedSlugs = new HashSet<>();
            Set<String> seenSlugs = new HashSet<>();
            int maxPages = "GAP_TO_FAQ".equals(job.jobType()) ? 1 : MAX_PAGES;
            UUID forcedTargetArticleId = extractTargetArticleId(job);
            int sectionCount = 0;
            int persistedPages = 0;
            for (KnowledgeCurationDraft.Proposal rawProposal : proposals) {
                KnowledgeCurationDraft.Proposal proposal = normalizeForJob(job, rawProposal, forcedTargetArticleId);
                if (!seenSlugs.add(proposal.slug())) {
                    warnings.add("DUPLICATE_SLUG");
                    items.add(conflictItem(proposal, null, "DUPLICATE_SLUG"));
                    continue;
                }
                if (persistedPages >= maxPages) {
                    warnings.add("OUTPUT_PAGE_LIMIT_TRUNCATED");
                    break;
                }
                Map<String, Object> item = persistProposal(scope, job, proposal, articleBySlug);
                items.add(item);
                if ("IN_REVIEW".equals(item.get("status"))) {
                    persistedPages++;
                    persistedSlugs.add(proposal.slug());
                    sectionCount += (Integer) item.remove("sectionCount");
                }
                if (sectionCount > MAX_SECTIONS) {
                    throw new BusinessException("CURATION_OUTPUT_LIMIT_EXCEEDED", HttpStatus.CONFLICT,
                            "策展输出章节数超过上限");
                }
            }
            // 链接在全部页面落库后解析，支持同一作业内新建页的 slug 目标。
            for (KnowledgeCurationDraft.Proposal proposal : proposals) {
                UUID from = articleBySlug.get(proposal.slug());
                if (from == null || !persistedSlugs.contains(proposal.slug())) {
                    continue;
                }
                for (KnowledgeCurationDraft.Link link : proposal.links()) {
                    UUID to = link.targetArticleId() != null
                            ? link.targetArticleId()
                            : resolveSlugLink(scope, link.targetSlug(), articleBySlug);
                    if (to == null || to.equals(from)) {
                        warnings.add("LINK_TARGET_NOT_FOUND");
                        continue;
                    }
                    links.insertProposed(scope.tenantId(), scope.communityId(), from, to,
                            link.relation(), link.label(), job.id());
                }
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("modelId", modelId);
            summary.put("promptVersion", promptVersion);
            summary.put("warnings", warnings);
            summary.put("proposals", items);
            String summaryJson = json.writeValueAsString(summary);
            int changed = jobs.markSucceeded(scope.tenantId(), scope.communityId(), job.id(), claimToken,
                    modelId, promptVersion, summaryJson);
            if (changed != 1) {
                throw new BusinessException("CURATION_LEASE_LOST", HttpStatus.CONFLICT,
                        "策展作业租约已失效");
            }
            return null;
        });
    }

    private Map<String, Object> persistProposal(TenantContext scope, JobRow job,
                                                KnowledgeCurationDraft.Proposal proposal,
                                                Map<String, UUID> articleBySlug) {
        UUID targetId;
        if ("UPDATE_PAGE".equals(proposal.action())) {
            KnowledgeArticle article = articles.lockArticleInScope(scope.tenantId(), scope.communityId(),
                            proposal.targetArticleId())
                    .orElseThrow(() -> new BusinessException("CURATION_TARGET_NOT_FOUND",
                            HttpStatus.CONFLICT, "策展目标知识页不存在"));
            if (revisions.findWorkingVersion(scope.tenantId(), scope.communityId(), article.getId())
                    .isPresent()) {
                articleBySlug.put(proposal.slug(), article.getId());
                return conflictItem(proposal, article.getId(), "ACTIVE_WORKING_REVISION");
            }
            targetId = article.getId();
        } else {
            var existing = articles.findBySlug(scope.tenantId(), scope.communityId(), proposal.slug());
            if (existing.isPresent()) {
                articleBySlug.put(proposal.slug(), existing.get().getId());
                return conflictItem(proposal, existing.get().getId(), "SLUG_CONFLICT");
            }
            KnowledgeArticle article = new KnowledgeArticle();
            article.setId(UUID.randomUUID());
            article.setTenantId(scope.tenantId());
            article.setCommunityId(scope.communityId());
            article.setSlug(proposal.slug());
            article.setPageType(proposal.pageType());
            article.setTitle(proposal.title());
            article.setContent(proposal.contentMd());
            article.setCategory(proposal.category());
            article.setStatus("DRAFT");
            article.setVersion(0L);
            article.setCreatedBy(job.createdBy());
            article.setCreatedAt(Instant.now());
            article.setUpdatedBy(job.createdBy());
            article.setUpdatedAt(Instant.now());
            articles.insertArticle(article);
            audiences.replace(scope.tenantId(), scope.communityId(), article.getId(),
                    List.of(new KnowledgeAudienceRule(KnowledgeAudienceRule.STAFF, null)));
            targetId = article.getId();
        }

        SectionSplitterService.SplitResult split = splitter.split(proposal.contentMd());
        int versionNo = revisions.maxVersionNo(scope.tenantId(), scope.communityId(), targetId) + 1;
        UUID versionId = UUID.randomUUID();
        String sourceKind = KnowledgeRevision.SOURCE_LLM_DRAFT;
        UUID parentVersionId = "UPDATE_PAGE".equals(proposal.action())
                ? articles.findArticleInScope(scope.tenantId(), scope.communityId(), targetId)
                        .map(KnowledgeArticle::getPublishedVersionId).orElse(null)
                : null;
        Instant now = Instant.now();
        revisions.insertVersion(new KnowledgeRevision(versionId, scope.tenantId(), scope.communityId(),
                targetId, versionNo, proposal.title(), proposal.summary(), proposal.aliases(),
                proposal.category(), proposal.contentMd(), split.h2Headings(),
                SectionSplitterService.sha256Hex(proposal.contentMd()), KnowledgeRevision.STATUS_IN_REVIEW,
                sourceKind, parentVersionId, job.id(), null, null, null, null, null,
                job.createdBy(), now, now));
        revisions.insertSections(scope.tenantId(), scope.communityId(), versionId, split.sections());

        String sourceLabel = switch (job.sourceType() == null ? "" : job.sourceType()) {
            case "ARTICLE_IDS" -> "存量知识页快照";
            case "KNOWLEDGE_GAP" -> "知识缺口与经理要点";
            default -> "导入来源";
        };
        List<KnowledgeCitation> citations = proposal.citations().stream()
                .map(citation -> new KnowledgeCitation(UUID.randomUUID(), versionId, null,
                        KnowledgeCitation.SOURCE_IMPORT_DOCUMENT, job.sourceId(),
                        sourceLabel, citation.locator(), citation.quote(), false, false))
                .toList();
        revisions.insertCitations(scope.tenantId(), scope.communityId(), versionId, citations);
        List<KnowledgeCitation> verified = citationVerifier.verifyAll(scope.tenantId(),
                scope.communityId(), versionId);
        long unverified = verified.stream().filter(citation -> !citation.verified()).count();
        KnowledgeContentGuardService.Warnings guard = contentGuard.scan(proposal.contentMd());
        int warningCount = guard.piiWarnings().size() + guard.dynamicFactWarnings().size();

        articleBySlug.put(proposal.slug(), targetId);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("action", proposal.action());
        item.put("articleId", targetId);
        item.put("revisionId", versionId);
        item.put("title", proposal.title());
        item.put("status", "IN_REVIEW");
        item.put("unverifiedCitationCount", unverified);
        item.put("warningCount", warningCount);
        item.put("suggestedAudience", proposal.suggestedAudience());
        item.put("sectionCount", split.sections().size());
        return item;
    }

    private Map<String, Object> conflictItem(KnowledgeCurationDraft.Proposal proposal, UUID articleId,
                                             String reason) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("action", proposal.action());
        item.put("articleId", articleId != null ? articleId : proposal.targetArticleId());
        item.put("revisionId", null);
        item.put("title", proposal.title());
        item.put("status", "CONFLICT_SKIPPED");
        item.put("unverifiedCitationCount", 0);
        item.put("warningCount", 0);
        item.put("conflictReason", reason);
        return item;
    }

    private UUID resolveSlugLink(TenantContext scope, String slug, Map<String, UUID> articleBySlug) {
        UUID created = articleBySlug.get(slug);
        if (created != null) {
            return created;
        }
        return articles.findBySlug(scope.tenantId(), scope.communityId(), slug)
                .map(KnowledgeArticle::getId).orElse(null);
    }

    private boolean renew(TenantContext scope, JobRow job, UUID claimToken) {
        return transactions.run(scope, () -> jobs.renewLease(scope.tenantId(), scope.communityId(),
                job.id(), claimToken)) == 1;
    }

    private boolean curationOutboundEnabled(TenantContext scope) {
        return transactions.run(scope, () -> outbound.find(scope.tenantId(), scope.communityId())
                .map(KnowledgeOutboundSettingsRepository.Settings::curationOutboundEnabled)
                .orElse(false));
    }

    private List<KnowledgeWikiService.WikiIndexPage> wikiPages(WikiScope scope) {
        KnowledgeWikiService.WikiIndexResult flat =
                wiki.index(scope, KnowledgeWikiService.MODE_FLAT, null);
        if (!flat.pages().isEmpty()) {
            return cap(flat.pages());
        }
        List<KnowledgeWikiService.WikiIndexPage> pages = new ArrayList<>();
        for (KnowledgeWikiService.WikiCategory category : flat.categories()) {
            pages.addAll(wiki.index(scope, KnowledgeWikiService.MODE_CATEGORY_PAGES,
                    category.category()).pages());
            if (pages.size() >= MAX_WIKI_PAGES) {
                break;
            }
        }
        return cap(pages);
    }

    private static List<KnowledgeWikiService.WikiIndexPage> cap(
            List<KnowledgeWikiService.WikiIndexPage> pages) {
        return pages.size() <= MAX_WIKI_PAGES ? pages : pages.subList(0, MAX_WIKI_PAGES);
    }

    private static KnowledgeCurationRuntimeClient.WikiIndexPagePayload payload(
            KnowledgeWikiService.WikiIndexPage page) {
        return new KnowledgeCurationRuntimeClient.WikiIndexPagePayload(page.pageId(), page.title(),
                page.pageType(), page.category(), page.summary(), page.aliases(), page.headings(),
                page.supersededByPageId());
    }

    private UUID extractTargetArticleId(JobRow job) {
        if (job.requestJson() == null || job.requestJson().isBlank()) {
            return null;
        }
        try {
            var node = json.readTree(job.requestJson());
            String raw = node == null ? "" : node.path("targetArticleId").asText("");
            return raw.isBlank() ? null : UUID.fromString(raw);
        } catch (RuntimeException ex) {
            log.warn("解析 GAP_TO_FAQ targetArticleId 失败 jobId={} error={}",
                    job.id(), ex.getClass().getSimpleName());
            return null;
        }
    }

    private KnowledgeCurationDraft.Proposal normalizeForJob(
            JobRow job, KnowledgeCurationDraft.Proposal proposal, UUID forcedTargetArticleId) {
        if (!"GAP_TO_FAQ".equals(job.jobType())) {
            return proposal;
        }
        String pageType = proposal.pageType() == null ? "FAQ" : proposal.pageType();
        if (forcedTargetArticleId != null) {
            return new KnowledgeCurationDraft.Proposal(
                    "UPDATE_PAGE", forcedTargetArticleId, proposal.slug(), proposal.title(),
                    proposal.summary(), proposal.aliases(), proposal.category(), pageType,
                    proposal.suggestedAudience(), proposal.contentMd(), proposal.links(),
                    proposal.citations());
        }
        if (proposal.pageType() == null) {
            return new KnowledgeCurationDraft.Proposal(
                    proposal.action(), proposal.targetArticleId(), proposal.slug(), proposal.title(),
                    proposal.summary(), proposal.aliases(), proposal.category(), pageType,
                    proposal.suggestedAudience(), proposal.contentMd(), proposal.links(),
                    proposal.citations());
        }
        return proposal;
    }

    private void fail(TenantContext scope, JobRow job, UUID claimToken, String errorCode) {
        try {
            transactions.run(scope, () -> jobs.markFailed(scope.tenantId(), scope.communityId(),
                    job.id(), claimToken, errorCode));
        } catch (RuntimeException failure) {
            log.error("ops_alert event=knowledge_curation status=fail_mark_failed jobId={} "
                    + "failureType={}", job.id(), failure.getClass().getSimpleName());
        }
    }
}
