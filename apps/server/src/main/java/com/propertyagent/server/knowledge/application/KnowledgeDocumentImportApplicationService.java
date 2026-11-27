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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** 21.b 同步导入编排；文件解析与 MinIO 调用均在数据库短事务之外。 */
@Service
public class KnowledgeDocumentImportApplicationService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDocumentImportApplicationService.class);

    private static final String INTERRUPTED_DETAIL = "导入处理已中断，未生成草稿。请使用新的幂等键安全重试";

    private final DocumentImportKeyCodec keyCodec;
    private final DocumentImportCredentialRepository credentials;
    private final DocumentImportDatabaseTransactions transactions;
    private final DocumentSourceWorkflow workflow;
    private final KnowledgeArticleRepository articles;
    private final KnowledgePageBootstrapService pageBootstrap;
    private final CurrentActorService actors;
    private final AuditEventService audits;
    private final ObjectMapper json;

    public KnowledgeDocumentImportApplicationService(DocumentImportKeyCodec keyCodec,
                                                      DocumentImportCredentialRepository credentials,
                                                      DocumentImportDatabaseTransactions transactions,
                                                      DocumentSourceWorkflow workflow,
                                                      KnowledgeArticleRepository articles,
                                                      KnowledgePageBootstrapService pageBootstrap,
                                                      CurrentActorService actors,
                                                      AuditEventService audits,
                                                      ObjectMapper json) {
        this.keyCodec = keyCodec;
        this.credentials = credentials;
        this.transactions = transactions;
        this.workflow = workflow;
        this.articles = articles;
        this.pageBootstrap = pageBootstrap;
        this.actors = actors;
        this.audits = audits;
        this.json = json;
    }

    public SourceWorkflowOutcome<KnowledgeDocumentImportResponse> importDocument(
            MultipartFile file, String title, String category, String rawKey) {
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
        String physicalKey = keyCodec.physicalKey(context.tenantId(), context.communityId(), actor.accountId(),
                DocumentImportKeyCodec.OPERATION_ID, normalizedKey);

        DocumentSourceWorkflow.UploadSpec<KnowledgeDocumentImportResponse> spec =
                new DocumentSourceWorkflow.UploadSpec<>(file, physicalKey, "knowledge_document_import",
                        INTERRUPTED_DETAIL, "知识草稿不存在",
                        temp -> keyCodec.requestFingerprint(temp.sha256(), temp.sourceFormat(), temp.size(),
                                normalizedTitle, normalizedCategory),
                        KnowledgeDocumentImportResponse.class,
                        (response, claimToken) -> credentials.successSourceVisible(context.tenantId(),
                                context.communityId(), response.articleId(), claimToken),
                        (ctx, act, key, claimToken, content, temp, objectKey, createdAt, completionBudget) ->
                                complete(ctx, act, key, claimToken, content, temp, objectKey, createdAt,
                                        completionBudget, normalizedTitle, normalizedCategory));
        return workflow.execute(context, actor, spec);
    }

    private KnowledgeDocumentImportResponse complete(TenantContext context,
                                                      CurrentActorService.InternalActor actor,
                                                      String physicalKey, UUID claimToken, String content,
                                                      DocumentImportTempFile temp, String objectKey,
                                                      Instant createdAt,
                                                      DocumentImportRequestBudget budget,
                                                      String normalizedTitle, String normalizedCategory) {
        UUID articleId = UUID.randomUUID();
        KnowledgeDocumentImportResponse response = new KnowledgeDocumentImportResponse(articleId,
                normalizedTitle, normalizedCategory, "DRAFT", temp.sourceFormat(), createdAt);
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
                UUID sourceDocumentId = UUID.randomUUID();
                credentials.insertSourceDocument(sourceDocumentId, context.tenantId(), context.communityId(),
                        claimToken, temp.sourceFormat(), temp.sha256(), temp.size(), objectKey,
                        KnowledgeSourceText.bound(content), actor.accountId(), createdAt,
                        createdAt.plusSeconds(90L * 24 * 60 * 60));
                credentials.linkSourceToArticle(context.tenantId(), context.communityId(), sourceDocumentId,
                        response.articleId(), createdAt);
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
        return response;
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

    private String encodeSuccess(KnowledgeDocumentImportResponse response) {
        return json.writeValueAsString(response);
    }

    private static BusinessException badRequest(String code, String detail) {
        return new BusinessException(code, HttpStatus.BAD_REQUEST, detail);
    }
}
