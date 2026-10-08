package com.propertyagent.server.importjob.application;

import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.domain.ImportError;
import com.propertyagent.server.importjob.dto.ImportBatchHistoryItem;
import com.propertyagent.server.importjob.dto.ImportBatchHistoryPage;
import com.propertyagent.server.importjob.dto.ImportBatchResponse;
import com.propertyagent.server.importjob.dto.ImportBatchResponseAssembler;
import com.propertyagent.server.importjob.dto.ImportBatchStatusCounts;
import com.propertyagent.server.importjob.dto.ImportErrorItem;
import com.propertyagent.server.importjob.dto.ImportErrorPage;
import com.propertyagent.server.importjob.dto.ImportMappingPreviewResponse;
import com.propertyagent.server.importjob.repository.ImportJobRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import com.propertyagent.server.workflow.api.TaskQueryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 导入应用服务门面（契约 tag imports 7 个操作，P003-M2-3 步骤 5/6）。
 *
 * <p>上传/重校验只登记校验任务（202，Outbox 模式：任务与批次同事务写入，
 * ADR-010）；确认走 {@link ImportConfirmService}（同步事务 + 幂等键）；
 * 错误列表/报告与批次详情为只读查询。Controller 只做协议适配（编码约定 §2.2）。</p>
 */
@Service
public class ImportApplicationService {

    /** 校验任务类型（与 ImportValidateTaskHandler.type 一致）。 */
    public static final String TASK_TYPE_VALIDATE = "import_validate";

    private static final Logger log = LoggerFactory.getLogger(ImportApplicationService.class);

    private final ImportJobRepository importJobRepository;
    private final ImportFileService importFileService;
    private final ImportTemplateValidator importTemplateValidator;
    private final ImportConfirmService importConfirmService;
    private final TaskEnqueueService taskEnqueueService;
    private final TaskQueryService taskQueryService;
    private final ObjectMapper objectMapper;

    public ImportApplicationService(ImportJobRepository importJobRepository,
                                    ImportFileService importFileService,
                                    ImportTemplateValidator importTemplateValidator,
                                    ImportConfirmService importConfirmService,
                                    TaskEnqueueService taskEnqueueService,
                                    TaskQueryService taskQueryService,
                                    ObjectMapper objectMapper) {
        this.importJobRepository = importJobRepository;
        this.importFileService = importFileService;
        this.importTemplateValidator = importTemplateValidator;
        this.importConfirmService = importConfirmService;
        this.taskEnqueueService = taskEnqueueService;
        this.taskQueryService = taskQueryService;
        this.objectMapper = objectMapper;
    }

    // ---------- 上传（假设 6：硬校验 + MinIO + 登记校验任务，202） ----------

    @Transactional
    public ImportBatchResponse upload(MultipartFile file) {
        TenantContext ctx = requireContext();
        importFileService.validateUpload(file);
        // 结构校验必须早于任意持久副作用（对象存储写入、ImportBatch、WorkflowTask）：
        // 不支持模板 → 400 UNSUPPORTED_TEMPLATE 且三者零新增（FR-ADM-007、AC-046）
        importTemplateValidator.assertSupportedTemplate(file);

        // 原文件先入对象存储（事务外副作用：失败不产生批次）
        String objectKey;
        try (InputStream in = file.getInputStream()) {
            objectKey = importFileService.storeOriginal(ctx.tenantId(), file.getOriginalFilename(), in);
        } catch (IOException ex) {
            // 对象存储故障是服务端问题，不是文件问题（INVALID_FILE 仅限文件格式/大小，契约 400）
            throw new BusinessException("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                    "对象存储服务暂不可用，请稍后重试");
        }

        ImportBatch batch = new ImportBatch();
        batch.setId(UUID.randomUUID());
        batch.setTenantId(ctx.tenantId());
        batch.setCommunityId(ctx.communityId());
        batch.setFileName(file.getOriginalFilename());
        batch.setTemplateVersion(ImportFileService.TEMPLATE_VERSION);
        batch.setStatus(ImportBatch.STATUS_VALIDATING);
        batch.setObjectKey(objectKey);
        batch.setTotalRows(0);
        batch.setValidRows(0);
        batch.setErrorCount(0);
        batch.setCreatedBy(ctx.operatorId());
        batch.setCreatedAt(Instant.now());
        importJobRepository.insertBatch(batch);

        UUID taskId = enqueueValidate(ctx, batch.getId(), objectKey);
        log.info("上传导入批次 batchId={} fileName={} operatorId={}",
                batch.getId(), file.getOriginalFilename(), ctx.operatorId());
        return ImportBatchResponseAssembler.from(batch, taskId);
    }

    // ---------- 映射预检（10.c，FR-ADM-007/AC-046：无持久副作用） ----------

    /**
     * 模板映射预检（契约 previewImportMapping，仅 ROLE-001）。
     *
     * <p>只解析请求文件的固定模板结构：不读取社区业务数据，不创建
     * ImportBatch/WorkflowTask/ImportError，不调用对象存储，不写 AuditEvent。
     * 不开启事务（不触碰数据库与 RLS 上下文）。文件为空/非 .xlsx/超 10 MiB/
     * 签名或解析失败 → 400 {@code INVALID_FILE}；可解析但版本或列头不支持 →
     * 200 {@code supported=false} 与稳定问题码。</p>
     */
    public ImportMappingPreviewResponse previewMapping(MultipartFile file) {
        requireContext();
        return importTemplateValidator.preview(file);
    }

    // ---------- 重新校验（INVALID → VALIDATING，202 + Location） ----------

    @Transactional
    public ImportBatchResponse revalidate(UUID batchId) {
        TenantContext ctx = requireContext();
        ImportBatch batch = importJobRepository.findBatchById(ctx.tenantId(), batchId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在"));
        if (!ImportBatch.STATUS_INVALID.equals(batch.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "仅 INVALID 状态可重新校验，当前：" + batch.getStatus());
        }
        batch.setStatus(ImportBatch.STATUS_VALIDATING);
        importJobRepository.updateBatch(batch);
        UUID taskId = enqueueValidate(ctx, batchId, batch.getObjectKey());
        log.info("重新校验批次 batchId={} operatorId={}", batchId, ctx.operatorId());
        return ImportBatchResponseAssembler.from(batch, taskId);
    }

    /** 登记校验任务（Outbox：与批次状态变更同事务）。 */
    private UUID enqueueValidate(TenantContext ctx, UUID batchId, String objectKey) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(
                    new ValidatePayload(batchId.toString(), objectKey));
        } catch (Exception ex) {
            throw new IllegalStateException("序列化任务载荷失败", ex);
        }
        return taskEnqueueService.enqueue(TASK_TYPE_VALIDATE, payload, batchId.toString());
    }

    // ---------- 只读查询 ----------

    @Transactional(readOnly = true)
    public ImportBatchResponse getBatch(UUID batchId) {
        TenantContext ctx = requireContext();
        ImportBatch batch = importJobRepository.findBatchById(ctx.tenantId(), batchId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在"));
        UUID taskId = taskQueryService.findLatestByBusinessKey(ctx.tenantId(), batchId.toString())
                .map(TaskQueryService.TaskBrief::taskId).orElse(null);
        return ImportBatchResponseAssembler.from(batch, taskId);
    }

    @Transactional(readOnly = true)
    public ImportErrorPage listErrors(UUID batchId, long offset, int limit) {
        TenantContext ctx = requireContext();
        if (importJobRepository.findBatchById(ctx.tenantId(), batchId).isEmpty()) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在");
        }
        long total = importJobRepository.countErrors(ctx.tenantId(), batchId);
        List<ImportErrorItem> items = importJobRepository
                .listErrors(ctx.tenantId(), batchId, offset, limit)
                .stream()
                .map(e -> new ImportErrorItem(e.getRowNo(), e.getField(),
                        e.getErrorCode(), e.getMessage(), e.getSuggestion()))
                .toList();
        return new ImportErrorPage(offset, limit, total, items);
    }

    // ---------- 批次历史（10.b，FR-ADM-012：只读白名单元数据 + 全量状态计数） ----------

    /**
     * 历史分页查询（契约 listImportBatches，仅 ROLE-001）。
     *
     * <p>REPEATABLE READ 只读事务保证 items/total/statusCounts 同一读快照
     * （ExecPlan §6；PostgreSQL 事务级快照）；查询显式携带租户条件，
     * RLS 上下文由 TenantSqlInterceptor 注入（双重保护）。
     * 行载体仅取白名单投影列，组装时不带 fileName/objectKey/createdBy。</p>
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ImportBatchHistoryPage listBatches(long offset, int limit) {
        TenantContext ctx = requireContext();
        long total = importJobRepository.countBatchesByCommunity(ctx.tenantId(), ctx.communityId());
        java.util.Map<String, Long> byStatus = importJobRepository
                .countBatchesByStatus(ctx.tenantId(), ctx.communityId());
        List<ImportBatchHistoryItem> items = importJobRepository
                .listBatchesPage(ctx.tenantId(), ctx.communityId(), offset, limit)
                .stream()
                .map(b -> new ImportBatchHistoryItem(
                        b.getId(), b.getTemplateVersion(), b.getStatus(),
                        b.getTotalRows(), b.getValidRows(), b.getErrorCount(),
                        ImportBatchResponseAssembler.parseSummaryShared(b.getSummary()),
                        b.getCreatedAt(), b.getConfirmedAt()))
                .toList();
        ImportBatchStatusCounts counts = new ImportBatchStatusCounts(
                statusCount(byStatus, ImportBatch.STATUS_UPLOADED),
                statusCount(byStatus, ImportBatch.STATUS_VALIDATING),
                statusCount(byStatus, ImportBatch.STATUS_INVALID),
                statusCount(byStatus, ImportBatch.STATUS_READY),
                statusCount(byStatus, ImportBatch.STATUS_CONFIRMED),
                statusCount(byStatus, ImportBatch.STATUS_FAILED));
        return new ImportBatchHistoryPage(offset, limit, total, items, counts);
    }

    private static int statusCount(java.util.Map<String, Long> byStatus, String status) {
        return byStatus.getOrDefault(status, 0L).intValue();
    }

    @Transactional(readOnly = true)
    public byte[] downloadErrorReport(UUID batchId) {
        TenantContext ctx = requireContext();
        if (importJobRepository.findBatchById(ctx.tenantId(), batchId).isEmpty()) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在");
        }
        List<ImportError> errors = importJobRepository.listErrors(ctx.tenantId(), batchId, 0, Integer.MAX_VALUE);
        try {
            return importFileService.generateErrorReport(errors);
        } catch (IOException ex) {
            throw new BusinessException("REPORT_GENERATION_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "错误报告生成失败");
        }
    }

    // ---------- 确认（假设 5/7：同步事务 + 幂等键三态） ----------

    /**
     * 确认整批写入。
     *
     * <p>必须开启事务：RLS 上下文经 TenantSqlInterceptor 注入仅活动事务生效
     * （P003-M2-3 发现 10）；同时保证 {@code ImportConfirmService.doConfirm}
     * 的写入原子性（其 @Transactional 因同 class 自调用不生效，见其类注释）。</p>
     */
    @Transactional
    public ImportConfirmService.ConfirmResult confirm(UUID batchId, String idempotencyKey,
                                                      Long expectedVersion) {
        TenantContext ctx = requireContext();
        ImportBatch batch = importJobRepository.findBatchById(ctx.tenantId(), batchId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "导入批次不存在"));
        try (InputStream in = importFileService.loadOriginal(batch.getObjectKey())) {
            return importConfirmService.confirm(batchId, idempotencyKey, expectedVersion, in);
        } catch (IOException ex) {
            throw new BusinessException("FILE_READ_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "读取原文件失败：" + ex.getMessage());
        }
    }

    // ---------- 私有辅助 ----------

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    /** 校验任务载荷（import_validate：批次 + 原文件对象 Key）。 */
    private record ValidatePayload(String batchId, String objectKey) {
    }
}