package com.propertyagent.server.importjob.controller;

import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.importjob.application.ImportApplicationService;
import com.propertyagent.server.importjob.application.ImportConfirmService;
import com.propertyagent.server.importjob.application.ImportFileService;
import com.propertyagent.server.importjob.dto.ImportBatchHistoryPage;
import com.propertyagent.server.importjob.dto.ImportBatchResponse;
import com.propertyagent.server.importjob.dto.ImportErrorPage;
import com.propertyagent.server.importjob.dto.ImportMappingPreviewResponse;
import com.propertyagent.server.shared.BusinessException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;

/**
 * 台账导入端点（契约 tag imports 7 个操作，FR-ADM-007/008/009）。
 *
 * <p>只做协议适配（编码约定 §2.2）：上传/重校验 202 + Location（异步任务）；
 * 确认 200 同步 + Idempotency-Replayed 重放头 + If-Match 乐观锁；
 * 路由角色门禁在 SecurityConfig（读 ROLE-001/002/003，写 ROLE-001）。</p>
 */
@RestController
@RequestMapping("/api/v1/imports")
@Validated
public class ImportController {

    private final ImportApplicationService applicationService;
    private final ImportFileService importFileService;
    private final ObjectMapper objectMapper;

    public ImportController(ImportApplicationService applicationService,
                            ImportFileService importFileService,
                            ObjectMapper objectMapper) {
        this.applicationService = applicationService;
        this.importFileService = importFileService;
        this.objectMapper = objectMapper;
    }

    /** 下载模板（契约 downloadImportTemplate，ROLE-001）。 */
    @GetMapping("/template")
    public ResponseEntity<byte[]> downloadImportTemplate() throws IOException {
        byte[] content = importFileService.generateTemplate();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=import_template_v" + ImportFileService.TEMPLATE_VERSION + ".xlsx")
                .body(content);
    }

    /** 上传台账 Excel（契约 uploadImport，ROLE-001，202 + Location）。 */
    @PostMapping
    public ResponseEntity<ImportBatchResponse> uploadImport(
            @RequestPart("file") MultipartFile file) {
        ImportBatchResponse response = applicationService.upload(file);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .location(URI.create("/api/v1/imports/" + response.id()))
                .body(response);
    }

    /**
     * 模板映射预检（契约 previewImportMapping，FR-ADM-007/AC-046，仅 ROLE-001）。
     *
     * <p>只解析请求文件的固定 V1 模板结构，返回固定 8 列匹配状态与问题码；
     * 不创建批次/任务/错误/审计，不写对象存储，不返回原始表头或数据行。
     * 权限由 SecurityConfig 的 {@code /api/v1/imports/**} → ROLE-001 覆盖
     * （匿名 401、其他角色 403）。</p>
     */
    @PostMapping("/mapping-preview")
    public ImportMappingPreviewResponse previewImportMapping(
            @RequestPart("file") MultipartFile file) {
        return applicationService.previewMapping(file);
    }

    /**
     * 导入批次历史（契约 listImportBatches，FR-ADM-012，仅 ROLE-001）。
     *
     * <p>集合路由与上传 POST 同路径；只读白名单元数据 + 全量状态计数，
     * 响应不含文件名/任务 ID/文件内容或逐行错误。权限在 SecurityConfig
     * 以精确 GET matcher 限定（先于批次详情通配规则）。
     * 分页越界由方法体显式校验（契约 400；类级 @Validated 代理路径无
     * ConstraintViolationException 400 映射，不走注解校验）。</p>
     */
    @GetMapping
    public ImportBatchHistoryPage listImportBatches(
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        if (offset < 0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "offset 不可为负");
        }
        if (limit < 1 || limit > 100) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "limit 取值须在 1..100");
        }
        return applicationService.listBatches(offset, limit);
    }

    /** 批次详情（契约 getImportBatch，ROLE-001/002/003）。 */
    @GetMapping("/{importBatchId}")
    public ImportBatchResponse getImportBatch(@PathVariable UUID importBatchId) {
        return applicationService.getBatch(importBatchId);
    }

    /**
     * 逐行错误列表（契约 listImportErrors，ROLE-001/002/003）。
     *
     * <p>分页越界由方法体显式校验（契约 400；与 {@link #listImportBatches} 同款）：
     * 类级 {@code @Validated} 代理路径抛 ConstraintViolationException 无 400 映射，
     * 注解校验会返回 500，故不走注解（P016-B03-DEFECT）。</p>
     */
    @GetMapping("/{importBatchId}/errors")
    public ImportErrorPage listImportErrors(
            @PathVariable UUID importBatchId,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        if (offset < 0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "offset 不可为负");
        }
        if (limit < 1 || limit > 100) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "limit 取值须在 1..100");
        }
        return applicationService.listErrors(importBatchId, offset, limit);
    }

    /** 下载错误报告（契约 downloadImportErrorReport，ROLE-001）。 */
    @GetMapping("/{importBatchId}/errors/report")
    public ResponseEntity<byte[]> downloadImportErrorReport(@PathVariable UUID importBatchId) {
        byte[] content = applicationService.downloadErrorReport(importBatchId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=import_errors.xlsx")
                .body(content);
    }

    /** 重新校验（契约 revalidateImport，ROLE-001，202 + Location）。 */
    @PostMapping("/{importBatchId}/revalidate")
    public ResponseEntity<ImportBatchResponse> revalidateImport(@PathVariable UUID importBatchId) {
        ImportBatchResponse response = applicationService.revalidate(importBatchId);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .location(URI.create("/api/v1/imports/" + response.id()))
                .body(response);
    }

    /** 确认整批写入（契约 confirmImport，ROLE-001，幂等键 + If-Match 版本）。 */
    @PostMapping("/{importBatchId}/confirm")
    public ResponseEntity<ImportBatchResponse> confirmImport(
            @PathVariable UUID importBatchId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        Long expectedVersion = parseVersion(ifMatch);
        ImportConfirmService.ConfirmResult result = applicationService.confirm(
                importBatchId, idempotencyKey, expectedVersion);
        ImportBatchResponse response = readResponse(result.responseJson());
        HttpHeaders headers = new HttpHeaders();
        if (result.replayed()) {
            headers.add("Idempotency-Replayed", "true");
        }
        return ResponseEntity.ok().headers(headers).body(response);
    }

    private Long parseVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(ifMatch.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException("INVALID_VERSION", HttpStatus.BAD_REQUEST, "If-Match 版本号格式不正确");
        }
    }

    private ImportBatchResponse readResponse(String json) {
        try {
            return objectMapper.readValue(json, ImportBatchResponse.class);
        } catch (Exception ex) {
            throw new IllegalStateException("反序列化确认结果失败", ex);
        }
    }
}