package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * V30 来源上传单一编排：安全解析、15 秒预算、凭据 claim/24h 重放、MinIO 补偿与
 * 失败快照。
 *
 * <p>知识页导入与待编译来源只在「完成事务做什么」上不同：前者写知识页 + 1:N 链接，
 * 后者只写来源文档。这样 {@code claimOrReplay}、对账恢复与对象补偿只有一份实现。</p>
 */
@Component
public class DocumentSourceWorkflow {

    private static final Logger log = LoggerFactory.getLogger(DocumentSourceWorkflow.class);

    private static final String STATUS_PROCESSING = "PROCESSING";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_FAILED = "FAILED";

    private final DocumentImportTempFileService tempFiles;
    private final DocumentImportParserProcess parser;
    private final DocumentImportCredentialRepository credentials;
    private final DocumentImportDatabaseTransactions transactions;
    private final DocumentImportActivityRegistry activity;
    private final DocumentImportObjectStorage objects;
    private final ObjectMapper json;

    public DocumentSourceWorkflow(DocumentImportTempFileService tempFiles,
                                  DocumentImportParserProcess parser,
                                  DocumentImportCredentialRepository credentials,
                                  DocumentImportDatabaseTransactions transactions,
                                  DocumentImportActivityRegistry activity,
                                  DocumentImportObjectStorage objects,
                                  ObjectMapper json) {
        this.tempFiles = tempFiles;
        this.parser = parser;
        this.credentials = credentials;
        this.transactions = transactions;
        this.activity = activity;
        this.objects = objects;
        this.json = json;
    }

    public <T> SourceWorkflowOutcome<T> execute(TenantContext context,
                                                CurrentActorService.InternalActor actor,
                                                UploadSpec<T> spec) {
        DocumentImportRequestBudget budget = new DocumentImportRequestBudget();
        try (DocumentImportTempFile temp = tempFiles.receive(spec.file())) {
            String requestHash = spec.requestHash().apply(temp);
            ClaimDecision<T> claim = transactions.run(context, budget,
                    () -> claimOrReplay(context, actor, spec, requestHash));
            if (claim.outcome() != null) {
                return claim.outcome();
            }

            String content;
            try {
                content = parser.parse(temp, budget);
            } catch (DocumentImportProcessingException failure) {
                return fail(context, spec, claim.claimToken(), false,
                        new DocumentImportProblem(failure.code(), HttpStatus.valueOf(failure.status()),
                                failure.safeDetail()), budget);
            } catch (RuntimeException failure) {
                return fail(context, spec, claim.claimToken(), false, storageFailure(), budget);
            }

            if (!activity.start(spec.physicalKey())) {
                return fail(context, spec, claim.claimToken(), false,
                        new DocumentImportProblem("IMPORT_BUSY", HttpStatus.CONFLICT,
                                "文档解析进程繁忙，请稍后重试"), budget);
            }
            try {
                int markedPending = transactions.run(context, budget, () -> credentials.markObjectPending(
                        context.tenantId(), spec.physicalKey(), claim.claimToken()));
                if (markedPending != 1) {
                    log.error("ops_alert event={} status=pending_marker_missing", spec.eventName());
                    return recovering(spec);
                }

                String objectKey = claim.objectKey();
                try {
                    objects.put(temp.payload(), temp.size(), temp.sourceFormat(), objectKey, budget);
                } catch (Exception uncertainPut) {
                    log.error("ops_alert event={} status=object_put_failed failureType={}",
                            spec.eventName(), uncertainPut.getClass().getSimpleName());
                    return fail(context, spec, claim.claimToken(), true, storageFailure(), budget);
                }

                Instant createdAt = Instant.now();
                try {
                    T response = spec.completion().complete(context, actor, spec.physicalKey(),
                            claim.claimToken(), content, temp, objectKey, createdAt, budget);
                    return SourceWorkflowOutcome.success(response, false);
                } catch (RuntimeException completionFailure) {
                    log.error("ops_alert event={} status=completion_unknown failureType={}",
                            spec.eventName(), completionFailure.getClass().getSimpleName());
                    return resolveUnknownCompletion(context, spec, requestHash, claim.claimToken(), budget);
                }
            } finally {
                activity.finish(spec.physicalKey());
            }
        }
    }

    private <T> ClaimDecision<T> claimOrReplay(TenantContext context,
                                               CurrentActorService.InternalActor actor,
                                               UploadSpec<T> spec, String requestHash) {
        UUID claimToken = UUID.randomUUID();
        String objectKey = "knowledge-import/" + context.tenantId() + "/" + context.communityId()
                + "/" + UUID.randomUUID();
        Optional<DocumentImportCredential> acquired = credentials.tryClaim(context.tenantId(),
                context.communityId(), actor.accountId(), spec.physicalKey(), requestHash, claimToken, objectKey);
        if (acquired.isPresent()) {
            return new ClaimDecision<>(acquired.get().claimToken(), acquired.get().objectKey(), null);
        }

        DocumentImportCredential existing = credentials.findForUpdate(context.tenantId(), spec.physicalKey())
                .orElse(null);
        if (existing == null) {
            return new ClaimDecision<>(null, null, recovering(spec));
        }
        if (!requestHash.equals(existing.requestHash())) {
            return new ClaimDecision<>(null, null, failure(spec, "IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                    "相同幂等键对应了不同请求", false));
        }
        if (!context.tenantId().equals(existing.tenantId())
                || !context.communityId().equals(existing.communityId())
                || !actor.accountId().equals(existing.actorId())) {
            return new ClaimDecision<>(null, null, notFound(spec));
        }
        if (STATUS_PROCESSING.equals(existing.status())) {
            return new ClaimDecision<>(null, null, existing.claimActive()
                    ? failure(spec, "TASK_IN_PROGRESS", HttpStatus.CONFLICT, "相同上传请求仍在处理中", false)
                    : recovering(spec));
        }
        if (existing.objectPending()) {
            return new ClaimDecision<>(null, null, recovering(spec));
        }
        if (existing.retentionActive()) {
            if (STATUS_COMPLETED.equals(existing.status())) {
                T response = readSuccess(existing.responseJson(), spec.responseType());
                if (response == null || !spec.replayVisibility().visible(response, existing.claimToken())) {
                    return new ClaimDecision<>(null, null, notFound(spec));
                }
                return new ClaimDecision<>(null, null, SourceWorkflowOutcome.success(response, true));
            }
            if (STATUS_FAILED.equals(existing.status())) {
                return new ClaimDecision<>(null, null, readFailure(spec, existing.responseJson(), true));
            }
        }
        return new ClaimDecision<>(null, null, recovering(spec));
    }

    private <T> SourceWorkflowOutcome<T> resolveUnknownCompletion(TenantContext context, UploadSpec<T> spec,
                                                                  String requestHash, UUID claimToken,
                                                                  DocumentImportRequestBudget budget) {
        try {
            return transactions.run(context, budget, () -> {
                DocumentImportCredential latest = credentials.find(context.tenantId(), spec.physicalKey())
                        .orElse(null);
                if (latest == null) {
                    return failure(spec, "IMPORT_RECOVERING", HttpStatus.CONFLICT,
                            "上传结果正在安全恢复，请稍后重试", false);
                }
                if (!requestHash.equals(latest.requestHash())) {
                    return failure(spec, "IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                            "相同幂等键对应了不同请求", false);
                }
                if (STATUS_COMPLETED.equals(latest.status())) {
                    T response = readSuccess(latest.responseJson(), spec.responseType());
                    if (response == null || !spec.replayVisibility().visible(response, latest.claimToken())) {
                        return notFound(spec);
                    }
                    return SourceWorkflowOutcome.success(response, true);
                }
                if (STATUS_FAILED.equals(latest.status())) {
                    return readFailure(spec, latest.responseJson(), true);
                }
                if (STATUS_PROCESSING.equals(latest.status()) && claimToken.equals(latest.claimToken())) {
                    credentials.markFailure(context.tenantId(), spec.physicalKey(), claimToken, true,
                            encodeFailure(storageFailure()));
                    return failure(spec, "IMPORT_RECOVERING", HttpStatus.CONFLICT,
                            "上传结果正在安全恢复，请稍后重试", false);
                }
                return recovering(spec);
            });
        } catch (RuntimeException databaseUnavailable) {
            throw new BusinessException("SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "上传状态暂不可用，请稍后使用同一幂等键重试");
        }
    }

    private <T> SourceWorkflowOutcome<T> fail(TenantContext context, UploadSpec<T> spec, UUID claimToken,
                                              boolean objectPending, DocumentImportProblem problem,
                                              DocumentImportRequestBudget budget) {
        try {
            return transactions.run(context, budget, () -> {
                int changed = credentials.markFailure(context.tenantId(), spec.physicalKey(), claimToken,
                        objectPending, encodeFailure(problem));
                if (changed == 1) {
                    return SourceWorkflowOutcome.failure(problem, false);
                }
                DocumentImportCredential latest = credentials.find(context.tenantId(), spec.physicalKey())
                        .orElse(null);
                log.error("ops_alert event={} status=failure_update_missing latestStatus={} latestPending={}",
                        spec.eventName(), latest == null ? "missing" : latest.status(),
                        latest != null && latest.objectPending());
                if (latest != null && STATUS_COMPLETED.equals(latest.status())) {
                    T response = readSuccess(latest.responseJson(), spec.responseType());
                    if (response != null && spec.replayVisibility().visible(response, latest.claimToken())) {
                        return SourceWorkflowOutcome.success(response, true);
                    }
                }
                if (latest != null && STATUS_FAILED.equals(latest.status()) && !latest.objectPending()) {
                    return readFailure(spec, latest.responseJson(), true);
                }
                return recovering(spec);
            });
        } catch (RuntimeException databaseUnavailable) {
            throw new BusinessException("SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "上传状态暂不可用，请稍后使用同一幂等键重试");
        }
    }

    private <T> T readSuccess(String responseJson, Class<T> responseType) {
        if (responseJson == null) {
            return null;
        }
        try {
            return json.readValue(responseJson, responseType);
        } catch (JacksonException ignored) {
            return null;
        }
    }

    private <T> SourceWorkflowOutcome<T> readFailure(UploadSpec<T> spec, String responseJson, boolean replayed) {
        if (responseJson != null) {
            try {
                StoredProblem saved = json.readValue(responseJson, StoredProblem.class);
                if (saved != null && saved.code() != null && saved.detail() != null
                        && saved.status() >= 400 && saved.status() <= 599) {
                    return failure(spec, saved.code(), HttpStatus.valueOf(saved.status()), saved.detail(), replayed);
                }
            } catch (JacksonException | IllegalArgumentException ignored) {
                // 缺失/损坏的快照回退到确定的合成恢复问题。
            }
        }
        return failure(spec, "IMPORT_INTERRUPTED", HttpStatus.INTERNAL_SERVER_ERROR,
                spec.interruptedDetail(), replayed);
    }

    private String encodeFailure(DocumentImportProblem problem) {
        return json.writeValueAsString(new StoredProblem(problem.code(), problem.status().value(), problem.detail()));
    }

    private static DocumentImportProblem storageFailure() {
        return new DocumentImportProblem("IMPORT_STORAGE_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                "来源无法安全保存，请稍后使用新的幂等键重试");
    }

    private static <T> SourceWorkflowOutcome<T> recovering(UploadSpec<T> spec) {
        return failure(spec, "IMPORT_RECOVERING", HttpStatus.CONFLICT,
                "上传结果正在安全恢复，请稍后重试", false);
    }

    private static <T> SourceWorkflowOutcome<T> notFound(UploadSpec<T> spec) {
        return failure(spec, "NOT_FOUND", HttpStatus.NOT_FOUND, spec.notFoundDetail(), false);
    }

    private static <T> SourceWorkflowOutcome<T> failure(UploadSpec<T> spec, String code, HttpStatus status,
                                                        String detail, boolean replayed) {
        return SourceWorkflowOutcome.failure(new DocumentImportProblem(code, status, detail), replayed);
    }

    /** 一次上传的差异点：幂等键、重放可见性、失败文案与完成事务。 */
    public record UploadSpec<T>(
            MultipartFile file,
            String physicalKey,
            String eventName,
            String interruptedDetail,
            String notFoundDetail,
            Function<DocumentImportTempFile, String> requestHash,
            Class<T> responseType,
            ReplayVisibility<T> replayVisibility,
            Completion<T> completion
    ) { }

    @FunctionalInterface
    public interface ReplayVisibility<T> {
        boolean visible(T response, UUID claimToken);
    }

    @FunctionalInterface
    public interface Completion<T> {
        T complete(TenantContext context, CurrentActorService.InternalActor actor, String physicalKey,
                   UUID claimToken, String content, DocumentImportTempFile temp, String objectKey,
                   Instant createdAt, DocumentImportRequestBudget budget);
    }

    private record ClaimDecision<T>(UUID claimToken, String objectKey,
                                    SourceWorkflowOutcome<T> outcome) { }

    private record StoredProblem(String code, int status, String detail) { }
}
