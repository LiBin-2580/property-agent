package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.knowledge.domain.KnowledgeRevision;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationJobCreateRequest;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationJobResponse;
import com.propertyagent.server.knowledge.dto.KnowledgeCurationProposalItem;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository.SourceDocument;
import com.propertyagent.server.knowledge.repository.KnowledgeArticleRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeCurationJobRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeCurationJobRepository.JobRow;
import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeOutboundSettingsRepository;
import com.propertyagent.server.knowledge.repository.KnowledgeRevisionRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 策展作业受理与查询（P018 §6.2）。
 *
 * <p>仅 ROLE-001；创建前校验外发开关与小区日额度，同一幂等键同载荷重放返回
 * 既有作业，异载荷返回 409。所有输入在此归一为受信来源与请求快照，Worker
 * 只从数据库重建作业输入。</p>
 */
@Service
public class KnowledgeCurationJobApplicationService {

    static final Set<String> SUPPORTED_TYPES = Set.of(
            "COMPILE_IMPORT", "COMPILE_TEXT", "ENRICH_LEGACY", "GAP_TO_FAQ");
    static final int MAX_SOURCE_CHARS = 60_000;
    static final int MAX_GAP_IDS = 10;
    static final int MAX_MANAGER_GUIDANCE_CHARS = 5_000;

    private final KnowledgeCurationJobRepository jobs;
    private final DocumentImportCredentialRepository sources;
    private final KnowledgeArticleRepository articles;
    private final KnowledgeRevisionRepository revisions;
    private final KnowledgeGapRepository gaps;
    private final KnowledgeOutboundSettingsRepository outbound;
    private final KnowledgeReadAccessService readAccess;
    private final AuditEventService audits;
    private final ObjectMapper json;
    private final int dailyLimit;

    @Autowired
    public KnowledgeCurationJobApplicationService(
            KnowledgeCurationJobRepository jobs,
            DocumentImportCredentialRepository sources,
            KnowledgeArticleRepository articles,
            KnowledgeRevisionRepository revisions,
            KnowledgeGapRepository gaps,
            KnowledgeOutboundSettingsRepository outbound,
            KnowledgeReadAccessService readAccess,
            AuditEventService audits,
            ObjectMapper json,
            @Value("${app.knowledge.curation.daily-limit:20}") int dailyLimit) {
        this.jobs = jobs;
        this.sources = sources;
        this.articles = articles;
        this.revisions = revisions;
        this.gaps = gaps;
        this.outbound = outbound;
        this.readAccess = readAccess;
        this.audits = audits;
        this.json = json;
        this.dailyLimit = dailyLimit;
    }

    @Transactional
    public KnowledgeCurationJobResponse create(KnowledgeCurationJobCreateRequest request, String idempotencyKey) {
        TenantContext context = readAccess.requireManager("仅物业经理可提交知识编译作业").context();
        if (request == null || !SUPPORTED_TYPES.contains(request.jobType())) {
            throw badRequest("VALIDATION_FAILED", "不支持的策展作业类型");
        }
        if (request.articleIds() != null && request.articleIds().stream().anyMatch(java.util.Objects::isNull)) {
            throw badRequest("VALIDATION_FAILED", "articleIds 不能包含空值");
        }
        if (request.gapIds() != null && request.gapIds().stream().anyMatch(java.util.Objects::isNull)) {
            throw badRequest("VALIDATION_FAILED", "gapIds 不能包含空值");
        }
        String idemKey = normalizeIdemKey(idempotencyKey);
        String requestHash = requestHash(request);
        var existing = jobs.findByIdemKey(context.tenantId(), context.communityId(), idemKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }
        if (!curationOutboundEnabled(context)) {
            throw new BusinessException("EXTERNAL_SEND_DISABLED", HttpStatus.FORBIDDEN,
                    "策展外发开关未开启");
        }
        jobs.lockDailyQuota(context.tenantId(), context.communityId());
        var raced = jobs.findByIdemKey(context.tenantId(), context.communityId(), idemKey);
        if (raced.isPresent()) {
            return replay(raced.get(), requestHash);
        }
        if (jobs.countCreatedToday(context.tenantId(), context.communityId()) >= dailyLimit) {
            throw new BusinessException("CURATION_DAILY_LIMIT_EXCEEDED", HttpStatus.TOO_MANY_REQUESTS,
                    "今日策展作业已达上限");
        }

        Instant now = Instant.now();
        UUID jobId = UUID.randomUUID();
        SourceSnapshot source = resolveSource(context, request, now);
        Map<String, Object> requestJson = new LinkedHashMap<>();
        requestJson.put("jobType", request.jobType());
        requestJson.put("sourceDocumentId", source.sourceDocumentId());
        if (request.articleIds() != null) {
            requestJson.put("articleIds", request.articleIds());
        }
        if (!source.gapIds().isEmpty()) {
            requestJson.put("gapIds", source.gapIds());
        }
        if (source.targetArticleId() != null) {
            requestJson.put("targetArticleId", source.targetArticleId());
        }
        if (source.gapAudience() != null) {
            requestJson.put("audience", source.gapAudience());
        }
        JobRow job = new JobRow(jobId, context.tenantId(), context.communityId(), idemKey,
                request.jobType(), "QUEUED", source.sourceType(), source.sourceDocumentId(),
                null, null, null, "{}", null, null, null, context.operatorId(), now, now,
                null, null, requestHash, json.writeValueAsString(requestJson));
        int inserted = jobs.insert(job);
        if (inserted == 0) {
            if (!"COMPILE_IMPORT".equals(request.jobType())) {
                sources.deleteTextSourceDocument(context.tenantId(), context.communityId(),
                        source.sourceDocumentId());
            }
            JobRow winner = jobs.findByIdemKey(context.tenantId(), context.communityId(), idemKey)
                    .orElseThrow(() -> new BusinessException("IMPORT_RECOVERING", HttpStatus.CONFLICT,
                            "策展作业正在恢复，请稍后重试"));
            return replay(winner, requestHash);
        }
        if (!source.gapIds().isEmpty()) {
            gaps.insertCurationJobGaps(context.tenantId(), context.communityId(), jobId, source.gapIds());
        }
        audits.append(new OperationsEvent(UUID.randomUUID(), context.tenantId(), context.communityId(),
                now, AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_STAFF,
                context.operatorId(), null, null, "KNOWLEDGE_CURATION_JOB_CREATED", "L2",
                "knowledge_curation_job", jobId, null, "QUEUED", AuditEventService.RESULT_SUCCESS,
                null, null, Map.of("jobType", request.jobType(), "sourceType", source.sourceType(),
                        "sourceChars", source.charCount())));
        return toResponse(jobs.findById(context.tenantId(), context.communityId(), jobId).orElseThrow());
    }

    @Transactional(readOnly = true)
    public KnowledgeCurationJobResponse get(UUID jobId) {
        TenantContext context = readAccess.requireManager("仅物业经理可查看知识编译作业").context();
        JobRow job = jobs.findById(context.tenantId(), context.communityId(), jobId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "策展作业不存在"));
        return toResponse(job);
    }

    private SourceSnapshot resolveSource(TenantContext context, KnowledgeCurationJobCreateRequest request,
                                         Instant now) {
        return switch (request.jobType()) {
            case "COMPILE_IMPORT" -> compileImport(context, request);
            case "COMPILE_TEXT" -> compileText(context, request, now);
            case "ENRICH_LEGACY" -> enrichLegacy(context, request, now);
            case "GAP_TO_FAQ" -> gapToFaq(context, request, now);
            default -> throw badRequest("VALIDATION_FAILED", "不支持的策展作业类型");
        };
    }

    private SourceSnapshot compileImport(TenantContext context, KnowledgeCurationJobCreateRequest request) {
        if (request.sourceDocumentId() == null) {
            throw badRequest("VALIDATION_FAILED", "COMPILE_IMPORT 必须提供 sourceDocumentId");
        }
        SourceDocument source = sources.findSourceDocument(context.tenantId(), context.communityId(),
                        request.sourceDocumentId())
                .orElseThrow(() -> badRequest("VALIDATION_FAILED", "来源文档不存在"));
        if ("DELETED".equals(source.cleanupStatus()) || source.extractedText() == null
                || source.extractedText().isBlank()) {
            throw badRequest("VALIDATION_FAILED", "来源文档正文不可用");
        }
        int chars = charCount(source.extractedText());
        if (chars > MAX_SOURCE_CHARS) {
            throw badRequest("VALIDATION_FAILED", "来源文档超过 60,000 字上限");
        }
        return new SourceSnapshot("IMPORT_DOCUMENT", source.id(), chars, List.of(), null, null);
    }

    private SourceSnapshot compileText(TenantContext context, KnowledgeCurationJobCreateRequest request,
                                       Instant now) {
        String raw = request.rawText();
        if (raw == null || raw.isBlank()) {
            throw badRequest("VALIDATION_FAILED", "COMPILE_TEXT 必须提供 rawText");
        }
        if (charCount(raw) > MAX_SOURCE_CHARS) {
            throw badRequest("VALIDATION_FAILED", "粘贴文本超过 60,000 字上限");
        }
        UUID sourceId = UUID.randomUUID();
        sources.insertTextSourceDocument(sourceId, context.tenantId(), context.communityId(), raw,
                context.operatorId(), now);
        return new SourceSnapshot("TEXT", sourceId, charCount(raw), List.of(), null, null);
    }

    private SourceSnapshot enrichLegacy(TenantContext context, KnowledgeCurationJobCreateRequest request,
                                        Instant now) {
        List<UUID> articleIds = request.articleIds();
        if (articleIds == null || articleIds.isEmpty()) {
            throw badRequest("VALIDATION_FAILED", "ENRICH_LEGACY 必须提供 articleIds");
        }
        if (articleIds.size() > 20) {
            throw badRequest("VALIDATION_FAILED", "ENRICH_LEGACY 最多 20 篇文章");
        }
        StringBuilder text = new StringBuilder();
        for (UUID articleId : articleIds) {
            KnowledgeArticle article = articles.findArticleInScope(context.tenantId(),
                            context.communityId(), articleId)
                    .orElseThrow(() -> badRequest("VALIDATION_FAILED", "存量知识页不存在"));
            String content = revisions.findPublishedVersion(context.tenantId(), context.communityId(),
                            articleId)
                    .map(KnowledgeRevision::contentMd)
                    .orElse(article.getContent());
            if (content == null || content.isBlank()) {
                throw badRequest("VALIDATION_FAILED", "存量知识页正文为空");
            }
            if (text.length() > 0) {
                text.append("\n\n");
            }
            text.append("# ").append(article.getTitle()).append("\n\n").append(content);
            if (charCount(text.toString()) > MAX_SOURCE_CHARS) {
                throw badRequest("VALIDATION_FAILED", "存量知识页合计超过 60,000 字上限");
            }
        }
        UUID sourceId = UUID.randomUUID();
        sources.insertTextSourceDocument(sourceId, context.tenantId(), context.communityId(),
                text.toString(), context.operatorId(), now);
        return new SourceSnapshot("ARTICLE_IDS", sourceId, charCount(text.toString()), List.of(), null, null);
    }

    /** Phase 2（Q5/Q10）：勾选 1～10 条同受众 OPEN 缺口 + 必填经理答复要点 → 1 目标 FAQ 提案。 */
    private SourceSnapshot gapToFaq(TenantContext context, KnowledgeCurationJobCreateRequest request,
                                    Instant now) {
        List<UUID> rawGapIds = request.gapIds();
        if (rawGapIds == null || rawGapIds.isEmpty()) {
            throw badRequest("VALIDATION_FAILED", "GAP_TO_FAQ 必须提供 gapIds");
        }
        List<UUID> gapIds = new ArrayList<>(new java.util.LinkedHashSet<>(rawGapIds));
        if (gapIds.size() > MAX_GAP_IDS) {
            throw badRequest("VALIDATION_FAILED", "GAP_TO_FAQ 最多选择 10 条知识缺口");
        }
        String guidance = request.managerGuidance();
        if (guidance == null || guidance.isBlank()) {
            throw badRequest("VALIDATION_FAILED", "GAP_TO_FAQ 必须填写物业经理权威答复要点");
        }
        if (charCount(guidance) > MAX_MANAGER_GUIDANCE_CHARS) {
            throw badRequest("VALIDATION_FAILED", "答复要点超过 5,000 字上限");
        }
        List<KnowledgeGapRepository.GapRow> found = gaps.findByIds(
                context.tenantId(), context.communityId(), gapIds);
        if (found.size() != gapIds.size()) {
            throw badRequest("VALIDATION_FAILED", "部分知识缺口不存在");
        }
        String audience = null;
        for (KnowledgeGapRepository.GapRow gap : found) {
            if (!"OPEN".equals(gap.status())) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "仅 OPEN 状态的知识缺口可发起转 FAQ");
            }
            if (audience == null) {
                audience = gap.audience();
            } else if (!audience.equals(gap.audience())) {
                throw badRequest("VALIDATION_FAILED", "同一次 GAP_TO_FAQ 仅支持相同受众的知识缺口");
            }
        }
        KnowledgeArticle target = null;
        if (request.targetArticleId() != null) {
            target = articles.findArticleInScope(context.tenantId(), context.communityId(),
                            request.targetArticleId())
                    .orElseThrow(() -> badRequest("VALIDATION_FAILED", "目标知识页不存在"));
            if (!"PUBLISHED".equals(target.getStatus())) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "GAP_TO_FAQ 补充目标知识页必须为已发布状态");
            }
            if (revisions.findWorkingVersion(context.tenantId(), context.communityId(), target.getId())
                    .isPresent()) {
                throw new BusinessException("WORKING_REVISION_EXISTS", HttpStatus.CONFLICT,
                        "目标知识页存在活跃工作修订版，请先审核或丢弃");
            }
        }

        StringBuilder text = new StringBuilder();
        text.append("【作业约束】仅生成或更新 1 篇 FAQ 知识页（pageType=FAQ），严格依据物业经理答复要点编写，禁止编造未提及政策。\n");
        text.append("【缺口受众】").append(audience).append("\n\n");
        text.append("【业主高频脱敏问题】\n");
        for (int i = 0; i < found.size(); i++) {
            KnowledgeGapRepository.GapRow gap = found.get(i);
            text.append(i + 1).append(". ")
                    .append(gap.sampleQuestionRedacted() == null ? "（无样本）" : gap.sampleQuestionRedacted())
                    .append("（触发 ").append(gap.occurrenceCount()).append(" 次）\n");
        }
        text.append("\n【物业经理权威答复要点】\n").append(guidance.trim()).append('\n');
        if (target != null) {
            String currentContent = revisions.findPublishedVersion(context.tenantId(),
                            context.communityId(), target.getId())
                    .map(KnowledgeRevision::contentMd)
                    .orElse(target.getContent());
            text.append("\n【待补充目标已有知识页】\n")
                    .append("targetArticleId=").append(target.getId()).append('\n')
                    .append("slug=").append(target.getSlug()).append('\n')
                    .append("title=").append(target.getTitle()).append("\n\n")
                    .append(currentContent == null ? "" : currentContent);
        }
        String assembled = text.toString();
        if (charCount(assembled) > MAX_SOURCE_CHARS) {
            throw badRequest("VALIDATION_FAILED", "GAP_TO_FAQ 输入内容超过 60,000 字上限");
        }
        UUID sourceId = UUID.randomUUID();
        sources.insertTextSourceDocument(sourceId, context.tenantId(), context.communityId(),
                assembled, context.operatorId(), now);
        return new SourceSnapshot("KNOWLEDGE_GAP", sourceId, charCount(assembled),
                gapIds, target == null ? null : target.getId(), audience);
    }

    private boolean curationOutboundEnabled(TenantContext context) {
        return outbound.find(context.tenantId(), context.communityId())
                .map(KnowledgeOutboundSettingsRepository.Settings::curationOutboundEnabled)
                .orElse(false);
    }

    private KnowledgeCurationJobResponse replay(JobRow job, String requestHash) {
        if (job.requestHash() == null || !job.requestHash().equals(requestHash)) {
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                    job.requestHash() == null
                            ? "历史作业无法校验载荷，请使用新的幂等键"
                            : "相同幂等键对应了不同请求");
        }
        return toResponse(job);
    }

    private KnowledgeCurationJobResponse toResponse(JobRow job) {
        List<KnowledgeCurationProposalItem> proposals = new ArrayList<>();
        JsonNode summary = json.readTree(job.proposalSummaryJson() == null ? "{}" : job.proposalSummaryJson());
        JsonNode items = summary == null ? null : summary.get("proposals");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                proposals.add(new KnowledgeCurationProposalItem(
                        item.path("action").asText(""),
                        uuid(item, "articleId"),
                        uuid(item, "revisionId"),
                        item.path("title").asText(""),
                        item.path("status").asText(""),
                        item.path("unverifiedCitationCount").asInt(0),
                        item.path("warningCount").asInt(0),
                        item.has("conflictReason") && !item.get("conflictReason").isNull()
                                ? item.get("conflictReason").asText() : null,
                        item.path("suggestedAudience").asText(null)));
            }
        }
        return new KnowledgeCurationJobResponse(job.id(), job.jobType(), job.status(), job.errorCode(),
                proposals, job.createdAt(), job.updatedAt());
    }

    private static UUID uuid(JsonNode node, String field) {
        String value = node.path(field).asText("");
        return value.isBlank() ? null : UUID.fromString(value);
    }

    private String requestHash(KnowledgeCurationJobCreateRequest request) {
        StringBuilder material = new StringBuilder(request.jobType()).append('|');
        if (request.sourceDocumentId() != null) {
            material.append(request.sourceDocumentId());
        }
        if (request.rawText() != null) {
            material.append('|').append(request.rawText());
        }
        if (request.articleIds() != null) {
            material.append('|');
            request.articleIds().stream().sorted().forEach(id -> material.append(id).append(','));
        }
        if (request.gapIds() != null) {
            material.append("|gaps:");
            request.gapIds().stream().distinct().sorted().forEach(id -> material.append(id).append(','));
        }
        if (request.managerGuidance() != null) {
            material.append("|guidance:").append(request.managerGuidance().trim());
        }
        if (request.targetArticleId() != null) {
            material.append("|target:").append(request.targetArticleId());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(material.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("当前运行环境不支持 SHA-256", impossible);
        }
    }

    private static String normalizeIdemKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank() || rawKey.length() > 128
                || rawKey.chars().anyMatch(Character::isISOControl)) {
            throw badRequest("VALIDATION_FAILED", "Idempotency-Key 无效");
        }
        return rawKey.strip();
    }

    private static int charCount(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }

    private static BusinessException badRequest(String code, String detail) {
        return new BusinessException(code, HttpStatus.BAD_REQUEST, detail);
    }

    private record SourceSnapshot(String sourceType, UUID sourceDocumentId, int charCount,
                                  List<UUID> gapIds, UUID targetArticleId, String gapAudience) {
    }
}
