package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationSourceResponse;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * P018 待编译来源上传：复用 V30 安全解析与凭据幂等模型，只写
 * {@code knowledge_source_document}，不强建空草稿知识页。
 *
 * <p>90 天原件清理、24 小时凭据清理与失败对象补偿仍由
 * {@link DocumentImportMaintenanceService} 单一归口，因为两者共用同一凭据表与来源表。</p>
 */
@Service
public class KnowledgeCurationSourceApplicationService {

    private static final String INTERRUPTED_DETAIL = "来源处理已中断，未保存来源文档。请使用新的幂等键安全重试";

    private final DocumentImportKeyCodec keyCodec;
    private final DocumentImportCredentialRepository credentials;
    private final DocumentImportDatabaseTransactions transactions;
    private final DocumentSourceWorkflow workflow;
    private final KnowledgeReadAccessService readAccess;
    private final CurrentActorService actors;
    private final AuditEventService audits;
    private final ObjectMapper json;

    public KnowledgeCurationSourceApplicationService(DocumentImportKeyCodec keyCodec,
                                                     DocumentImportCredentialRepository credentials,
                                                     DocumentImportDatabaseTransactions transactions,
                                                     DocumentSourceWorkflow workflow,
                                                     KnowledgeReadAccessService readAccess,
                                                     CurrentActorService actors,
                                                     AuditEventService audits,
                                                     ObjectMapper json) {
        this.keyCodec = keyCodec;
        this.credentials = credentials;
        this.transactions = transactions;
        this.workflow = workflow;
        this.readAccess = readAccess;
        this.actors = actors;
        this.audits = audits;
        this.json = json;
    }

    public SourceWorkflowOutcome<KnowledgeCurationSourceResponse> uploadCurationSource(
            MultipartFile file, String rawKey) {
        KnowledgeReadAccessService.ReadAccess access =
                readAccess.requireManager("仅物业经理可上传待编译知识来源");
        TenantContext context = access.context();
        CurrentActorService.InternalActor actor = requireActor();
        String physicalKey;
        try {
            physicalKey = keyCodec.curationPhysicalKey(context.tenantId(), context.communityId(),
                    actor.accountId(), rawKey);
        } catch (IllegalArgumentException invalid) {
            throw badRequest("VALIDATION_FAILED", "Idempotency-Key 无效");
        }

        DocumentSourceWorkflow.UploadSpec<KnowledgeCurationSourceResponse> spec =
                new DocumentSourceWorkflow.UploadSpec<>(file, physicalKey, "knowledge_curation_source",
                        INTERRUPTED_DETAIL, "来源文档不存在",
                        temp -> keyCodec.sourceFingerprint(temp.sha256(), temp.sourceFormat(), temp.size()),
                        KnowledgeCurationSourceResponse.class,
                        (response, claimToken) -> credentials.successSourceDocumentVisible(context.tenantId(),
                                context.communityId(), response.sourceDocumentId(), claimToken),
                        (ctx, act, key, claimToken, content, temp, objectKey, createdAt, budget) ->
                                complete(ctx, act, physicalKey, claimToken, content, temp, objectKey,
                                        createdAt, budget));
        return workflow.execute(context, actor, spec);
    }

    private KnowledgeCurationSourceResponse complete(TenantContext context,
                                                     CurrentActorService.InternalActor actor,
                                                     String physicalKey, UUID claimToken, String content,
                                                     DocumentImportTempFile temp, String objectKey,
                                                     Instant createdAt, DocumentImportRequestBudget budget) {
        String extractedText = KnowledgeSourceText.bound(content);
        KnowledgeCurationSourceResponse response = new KnowledgeCurationSourceResponse(UUID.randomUUID(),
                temp.sourceFormat(), KnowledgeSourceText.charCount(extractedText),
                createdAt.plusSeconds(90L * 24 * 60 * 60), createdAt);
        transactions.run(context, budget, () -> {
            credentials.insertSourceDocument(response.sourceDocumentId(), context.tenantId(),
                    context.communityId(), claimToken, temp.sourceFormat(), temp.sha256(), temp.size(),
                    objectKey, extractedText, actor.accountId(), createdAt, response.originalExpiresAt());
            audits.append(new OperationsEvent(UUID.randomUUID(), context.tenantId(), context.communityId(),
                    createdAt, AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                    actor.accountId(), actor.displayName(), null, "KNOWLEDGE_CURATION_SOURCE_UPLOADED",
                    null, "knowledge_source_document", response.sourceDocumentId(), null, null,
                    AuditEventService.RESULT_SUCCESS, null, null,
                    Map.of("sourceFormat", temp.sourceFormat(), "fileSizeBytes", temp.size(),
                            "charCount", response.charCount())));
            if (credentials.markCompleted(context.tenantId(), physicalKey, claimToken,
                    json.writeValueAsString(response)) != 1) {
                throw new IllegalStateException("来源上传完成凭据已失去当前处理权");
            }
        });
        return response;
    }

    private CurrentActorService.InternalActor requireActor() {
        return actors.currentInternalActor()
                .orElseThrow(() -> new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                        "仅物业经理可上传待编译知识来源"));
    }

    private static BusinessException badRequest(String code, String detail) {
        return new BusinessException(code, HttpStatus.BAD_REQUEST, detail);
    }
}
