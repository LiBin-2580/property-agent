package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.dto.KnowledgeDocumentImportResponse;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 21.b 同步导入编排；文件解析与 MinIO 调用均在数据库短事务之外。 */
@Service
public class KnowledgeDocumentImportApplicationService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDocumentImportApplicationService.class);

    private static final String STATUS_PROCESSING = "PROCESSING";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String INTERRUPTED_DETAIL = "导入处理已中断，未生成草稿。请使用新的幂等键安全重试";

    private final DocumentImportKeyCodec keyCodec;
    private final DocumentImportTempFileService tempFiles;
    private final DocumentImportParserProcess parser;
    private final DocumentImportCredentialRepository credentials;
    private final DocumentImportDatabaseTransactions transactions;
    private final DocumentImportActivityRegistry activity;
    private final DocumentImportObjectStorage objects;
    private final KnowledgeArticleRepository articles;
    private final KnowledgePageBootstrapService pageBootstrap;
    private final CurrentActorService actors;
    private final AuditEventService audits;
    private final ObjectMapper json;

    public KnowledgeDocumentImportApplicationService(DocumentImportKeyCodec keyCodec,
                                                      DocumentImportTempFileService tempFiles,
                                                      DocumentImportParserProcess parser,
                                                      DocumentImportCredentialRepository credentials,
                                                      DocumentImportDatabaseTransactions transactions,
                                                      DocumentImportActivityRegistry activity,
                                                      DocumentImportObjectStorage objects,
                                                      KnowledgeArticleRepository articles,
                                                      KnowledgePageBootstrapService pageBootstrap,
                                                      CurrentActorService actors,
                                                      AuditEventService audits,
                                                      ObjectMapper json) {
        this.keyCodec = keyCodec;
        this.tempFiles = tempFiles;
        this.parser = parser;
        this.credentials = credentials;
        this.transactions = transactions;
        this.activity = activity;
        this.objects = objects;
        this.articles = articles;
        this.pageBootstrap = pageBootstrap;
        this.actors = actors;
        this.audits = audits;
        this.json = json;
    }

    public DocumentImportOutcome importDocument(MultipartFile file, String title, String category, String rawKey) {
        DocumentImportRequestBudget budget = new DocumentImportRequestBudget();
        TenantContext context = requireContext();
        CurrentActorService.InternalActor actor = requireImporter();
        String normalizedKey;
        try {
            normalizedKey = keyCodec.normalizeRawKey(rawKey);
        } catch (IllegalArgumentException invalid) {
            throw badRequest("VALIDATION_FAILED", "Idempotency-Key 无效");
        }
        String normalizedTitle = normalizeTitle(title);
        String normalizedCategory = transactions.run(context, budget,
                () -> normalizeCategory(context, category));

        try (DocumentImportTempFile temp = tempFiles.receive(file)) {
            String physicalKey = keyCodec.physicalKey(context.tenantId(), context.communityId(), actor.accountId(),
                    DocumentImportKeyCodec.OPERATION_ID, normalizedKey);
            String requestHash = keyCodec.requestFingerprint(temp.sha256(), temp.sourceFormat(), temp.size(),
                    normalizedTitle, normalizedCategory);
            ClaimDecision claim = transactions.run(context, budget,
                    () -> claimOrReplay(context, actor, physicalKey, requestHash));
            if (claim.outcome() != null) return claim.outcome();

            String content;
            try {
                content = parser.parse(temp, budget);
            } catch (DocumentImportProcessingException failure) {
                return fail(context, physicalKey, claim.claimToken(), false,
                        new DocumentImportProblem(failure.code(), HttpStatus.valueOf(failure.status()),
                                failure.safeDetail()), budget);
            } catch (RuntimeException failure) {
                return fail(context, physicalKey, claim.claimToken(), false, storageFailure(), budget);
            }

            if (!activity.start(physicalKey)) return fail(context, physicalKey, claim.claimToken(), false,
                    new DocumentImportProblem("IMPORT_BUSY", HttpStatus.CONFLICT,
                            "文档解析进程繁忙，请稍后重试"), budget);
            try {
                int markedPending = transactions.run(context, budget, () -> credentials.markObjectPending(
                        context.tenantId(), physicalKey, claim.claimToken()));
                if (markedPending != 1) {
                    log.error("ops_alert event=knowledge_document_import status=pending_marker_missing");
                    return recovering();
                }

                String objectKey = claim.objectKey();
                try {
                    objects.put(temp.payload(), temp.size(), temp.sourceFormat(), objectKey, budget);
                } catch (Exception uncertainPut) {
                    log.error("ops_alert event=knowledge_document_import status=object_put_failed failureType={}",
                            uncertainPut.getClass().getSimpleName());
                    return fail(context, physicalKey, claim.claimToken(), true, storageFailure(), budget);
                }

                Instant createdAt = Instant.now();
                UUID articleId = UUID.randomUUID();
                KnowledgeDocumentImportResponse response = new KnowledgeDocumentImportResponse(articleId,
                        normalizedTitle, normalizedCategory, "DRAFT", temp.sourceFormat(), createdAt);
                try {
                    complete(context, actor, physicalKey, claim.claimToken(), requestHash, response,
                            content, temp, objectKey, createdAt, budget);
                    return DocumentImportOutcome.success(response, false);
                } catch (RuntimeException completionFailure) {
                    log.error("ops_alert event=knowledge_document_import status=completion_unknown failureType={}",
                            completionFailure.getClass().getSimpleName());
                    return resolveUnknownCompletion(context, actor, physicalKey, requestHash,
                            claim.claimToken(), budget);
                }
            } finally {
                activity.finish(physicalKey);
            }
        }
    }

    private ClaimDecision claimOrReplay(TenantContext context, CurrentActorService.InternalActor actor,
                                        String physicalKey, String requestHash) {
        UUID claimToken = UUID.randomUUID();
        String objectKey = "knowledge-import/" + context.tenantId() + "/" + context.communityId()
                + "/" + UUID.randomUUID();
        Optional<DocumentImportCredential> acquired = credentials.tryClaim(context.tenantId(), context.communityId(),
                actor.accountId(), physicalKey, requestHash, claimToken, objectKey);
        if (acquired.isPresent()) {
            return new ClaimDecision(acquired.get().claimToken(), acquired.get().objectKey(), null);
        }

        DocumentImportCredential existing = credentials.findForUpdate(context.tenantId(), physicalKey)
                .orElse(null);
        if (existing == null) {
            return new ClaimDecision(null, null, recovering());
        }
        if (!requestHash.equals(existing.requestHash())) {
            return new ClaimDecision(null, null, failure("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                    "相同幂等键对应了不同请求", false));
        }
        if (!context.tenantId().equals(existing.tenantId())
                || !context.communityId().equals(existing.communityId())
                || !actor.accountId().equals(existing.actorId())) {
            return new ClaimDecision(null, null, notFound());
        }
        if (STATUS_PROCESSING.equals(existing.status())) {
            return new ClaimDecision(null, null, existing.claimActive()
                    ? failure("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "相同导入请求仍在处理中", false)
                    : recovering());
        }
        if (existing.objectPending()) {
            return new ClaimDecision(null, null, recovering());
        }
        if (existing.retentionActive()) {
            if (STATUS_COMPLETED.equals(existing.status())) {
                KnowledgeDocumentImportResponse response = readSuccess(existing.responseJson());
                if (response == null || !credentials.successSourceVisible(context.tenantId(), context.communityId(),
                        response.articleId(), existing.claimToken())) {
                    return new ClaimDecision(null, null, notFound());
                }
                return new ClaimDecision(null, null, DocumentImportOutcome.success(response, true));
            }
            if (STATUS_FAILED.equals(existing.status())) {
                return new ClaimDecision(null, null, readFailure(existing.responseJson(), true));
            }
        }
        return new ClaimDecision(null, null, recovering());
    }

    private void complete(TenantContext context, CurrentActorService.InternalActor actor, String physicalKey,
                          UUID claimToken, String requestHash, KnowledgeDocumentImportResponse response,
                          String content, DocumentImportTempFile temp, String objectKey, Instant createdAt,
                          DocumentImportRequestBudget budget) {
        transactions.run(context, budget, () -> {
            KnowledgeArticle article = new KnowledgeArticle();
            article.setId(response.articleId());
            article.setTenantId(context.tenantId());
            article.setCommunityId(context.communityId());
            article.setSlug("page-" + response.articleId().toString().replace("-", "").substring(0, 12));
            article.setTitle(response.title());
            article.setContent(content);
            article.setCategory(response.category());
            article.setStatus("DRAFT");
            article.setVersion(0L);
            article.setCreatedBy(actor.accountId());
            article.setCreatedAt(createdAt);
            article.setUpdatedBy(actor.accountId());
            article.setUpdatedAt(createdAt);
            try {
                articles.insertArticle(article);
            } catch (RuntimeException failure) {
                log.error("ops_alert event=knowledge_document_import status=transaction_stage_failed stage=article "
                        + "failureType={}", failure.getClass().getSimpleName());
                throw failure;
            }
            try {
                // P018：草稿页同步生成修订版 1、确定性章节与默认 STAFF 受众（仅 ROLE-001 可见）。
                pageBootstrap.initializeDraft(article, null, java.util.List.of(), java.util.List.of(),
                        KnowledgeRevision.SOURCE_IMPORT, actor.accountId());
            } catch (RuntimeException failure) {
                log.error("ops_alert event=knowledge_document_import status=transaction_stage_failed stage=revision "
                        + "failureType={}", failure.getClass().getSimpleName());
                throw failure;
            }
            try {
                credentials.insertSource(UUID.randomUUID(), context.tenantId(), context.communityId(), response.articleId(),
                        claimToken, temp.sourceFormat(), temp.sha256(), temp.size(), objectKey, actor.accountId(),
                        createdAt, createdAt.plusSeconds(90L * 24 * 60 * 60));
            } catch (RuntimeException failure) {
                log.error("ops_alert event=knowledge_document_import status=transaction_stage_failed stage=source "
                        + "failureType={}", failure.getClass().getSimpleName());
                throw failure;
            }
            try {
                audits.append(new OperationsEvent(UUID.randomUUID(), context.tenantId(), context.communityId(), createdAt,
                        AuditEventService.DOMAIN_OPERATIONS, AuditEventService.ACTOR_STAFF, actor.accountId(),
                        actor.displayName(), null, "KNOWLEDGE_DOCUMENT_IMPORTED", null,
                        "knowledge_article", response.articleId(), null, "DRAFT", AuditEventService.RESULT_SUCCESS,
                        null, null, Map.of("sourceFormat", temp.sourceFormat(), "fileSizeBytes", temp.size())));
            } catch (RuntimeException failure) {
                log.error("ops_alert event=knowledge_document_import status=transaction_stage_failed stage=audit "
                        + "failureType={}", failure.getClass().getSimpleName());
                throw failure;
            }
            try {
                if (credentials.markCompleted(context.tenantId(), physicalKey, claimToken,
                        encodeSuccess(response)) != 1) {
                    throw new IllegalStateException("导入完成凭据已失去当前处理权");
                }
            } catch (RuntimeException failure) {
                log.error("ops_alert event=knowledge_document_import status=transaction_stage_failed stage=credential "
                        + "failureType={}", failure.getClass().getSimpleName());
                throw failure;
            }
        });
    }

    private DocumentImportOutcome resolveUnknownCompletion(TenantContext context,
                                                            CurrentActorService.InternalActor actor,
                                                            String physicalKey, String requestHash, UUID claimToken,
                                                            DocumentImportRequestBudget budget) {
        try {
            return transactions.run(context, budget, () -> {
                DocumentImportCredential latest = credentials.find(context.tenantId(), physicalKey).orElse(null);
                if (latest == null) return failure("IMPORT_RECOVERING", HttpStatus.CONFLICT,
                        "导入完成状态待恢复，请稍后重试", false);
                if (!requestHash.equals(latest.requestHash())) {
                    return failure("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                            "相同幂等键对应了不同请求", false);
                }
                if (STATUS_COMPLETED.equals(latest.status())) {
                    KnowledgeDocumentImportResponse response = readSuccess(latest.responseJson());
                    if (response == null || !credentials.successSourceVisible(context.tenantId(), context.communityId(),
                            response.articleId(), latest.claimToken())) return notFound();
                    return DocumentImportOutcome.success(response, true);
                }
                if (STATUS_FAILED.equals(latest.status())) return readFailure(latest.responseJson(), true);
                if (STATUS_PROCESSING.equals(latest.status()) && claimToken.equals(latest.claimToken())) {
                    credentials.markFailure(context.tenantId(), physicalKey, claimToken, true,
                            encodeFailure(storageFailure()));
                    return failure("IMPORT_RECOVERING", HttpStatus.CONFLICT,
                            "导入完成状态待恢复，请稍后重试", false);
                }
                return recovering();
            });
        } catch (RuntimeException databaseUnavailable) {
            throw new BusinessException("SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "导入状态暂不可用，请稍后使用同一幂等键重试");
        }
    }

    private DocumentImportOutcome fail(TenantContext context, String physicalKey, UUID claimToken,
                                       boolean objectPending, DocumentImportProblem problem,
                                       DocumentImportRequestBudget budget) {
        try {
            return transactions.run(context, budget, () -> {
                int changed = credentials.markFailure(context.tenantId(), physicalKey, claimToken,
                        objectPending, encodeFailure(problem));
                if (changed == 1) return DocumentImportOutcome.failure(problem, false);
                DocumentImportCredential latest = credentials.find(context.tenantId(), physicalKey).orElse(null);
                log.error("ops_alert event=knowledge_document_import status=failure_update_missing latestStatus={} "
                                + "latestPending={}", latest == null ? "missing" : latest.status(),
                        latest != null && latest.objectPending());
                if (latest != null && STATUS_COMPLETED.equals(latest.status())) {
                    KnowledgeDocumentImportResponse response = readSuccess(latest.responseJson());
                    if (response != null && credentials.successSourceVisible(context.tenantId(),
                            context.communityId(), response.articleId(), latest.claimToken())) {
                        return DocumentImportOutcome.success(response, true);
                    }
                }
                if (latest != null && STATUS_FAILED.equals(latest.status()) && !latest.objectPending()) {
                    return readFailure(latest.responseJson(), true);
                }
                return recovering();
            });
        } catch (RuntimeException databaseUnavailable) {
            throw new BusinessException("SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "导入状态暂不可用，请稍后使用同一幂等键重试");
        }
    }

    private String normalizeTitle(String value) {
        if (value == null) throw badRequest("VALIDATION_FAILED", "知识标题无效");
        String title = DocumentImportKeyCodec.normalizeText(value);
        int codePoints = title.codePointCount(0, title.length());
        if (codePoints < 1 || codePoints > 200) throw badRequest("VALIDATION_FAILED", "知识标题无效");
        return title;
    }

    private String normalizeCategory(TenantContext context, String raw) {
        if (raw == null || raw.isBlank()) return null;
        String category = DocumentImportKeyCodec.normalizeText(raw);
        if (category.codePointCount(0, category.length()) > 64
                || !articles.categoryExists(context.tenantId(), context.communityId(), category)) {
            throw badRequest("VALIDATION_FAILED", "知识分类无效");
        }
        return category;
    }

    private TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null || context.tenantId() == null || context.communityId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return context;
    }

    private CurrentActorService.InternalActor requireImporter() {
        CurrentActorService.InternalActor actor = actors.currentInternalActor()
                .orElseThrow(() -> new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权导入知识文档"));
        if (actor.accountId() == null || actor.roles() == null || !actor.roles().contains("ROLE-001")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权导入知识文档");
        }
        return actor;
    }

    private KnowledgeDocumentImportResponse readSuccess(String responseJson) {
        if (responseJson == null) return null;
        try {
            return json.readValue(responseJson, KnowledgeDocumentImportResponse.class);
        } catch (JacksonException ignored) {
            return null;
        }
    }

    private DocumentImportOutcome readFailure(String responseJson, boolean replayed) {
        if (responseJson != null) {
            try {
                StoredProblem saved = json.readValue(responseJson, StoredProblem.class);
                if (saved != null && saved.code() != null && saved.detail() != null
                        && saved.status() >= 400 && saved.status() <= 599) {
                    return failure(saved.code(), HttpStatus.valueOf(saved.status()), saved.detail(), replayed);
                }
            } catch (JacksonException | IllegalArgumentException ignored) {
                // 缺失/损坏的快照回退到确定的合成恢复问题。
            }
        }
        return failure("IMPORT_INTERRUPTED", HttpStatus.INTERNAL_SERVER_ERROR, INTERRUPTED_DETAIL, replayed);
    }

    private String encodeSuccess(KnowledgeDocumentImportResponse response) {
        return json.writeValueAsString(response);
    }

    private String encodeFailure(DocumentImportProblem problem) {
        return json.writeValueAsString(new StoredProblem(problem.code(), problem.status().value(), problem.detail()));
    }

    private static DocumentImportProblem storageFailure() {
        return new DocumentImportProblem("IMPORT_STORAGE_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                "文档无法安全保存，请稍后使用新的幂等键重试");
    }

    private static DocumentImportOutcome recovering() {
        return failure("IMPORT_RECOVERING", HttpStatus.CONFLICT, "导入结果正在安全恢复，请稍后重试", false);
    }

    private static DocumentImportOutcome notFound() {
        return failure("NOT_FOUND", HttpStatus.NOT_FOUND, "知识草稿不存在", false);
    }

    private static DocumentImportOutcome failure(String code, HttpStatus status, String detail, boolean replayed) {
        return DocumentImportOutcome.failure(new DocumentImportProblem(code, status, detail), replayed);
    }

    private static BusinessException badRequest(String code, String detail) {
        return new BusinessException(code, HttpStatus.BAD_REQUEST, detail);
    }

    private record ClaimDecision(UUID claimToken, String objectKey, DocumentImportOutcome outcome) { }
    private record StoredProblem(String code, int status, String detail) { }
}
