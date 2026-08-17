package com.propertyagent.server.importjob.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.importjob.repository.ImportJobRepository;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.UUID;

/**
 * 导入校验任务处理器（workflow.api TaskHandler，P003-M2-3 步骤 5）。
 *
 * <p>由 WorkerDispatcher 在重建的租户上下文内调用（P003-M2-3 发现 4）：
 * 从 MinIO 取原文件 → 流式校验 → 写错误集与 summary → 批次置
 * INVALID/READY；抛异常即任务失败（FAILED，最小集无退避）。</p>
 */
@Component
public class ImportValidateTaskHandler implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(ImportValidateTaskHandler.class);

    private final ObjectMapper objectMapper;
    private final ImportJobRepository importJobRepository;
    private final ImportFileService importFileService;
    private final ImportValidationService validationService;

    public ImportValidateTaskHandler(ObjectMapper objectMapper,
                                     ImportJobRepository importJobRepository,
                                     ImportFileService importFileService,
                                     ImportValidationService validationService) {
        this.objectMapper = objectMapper;
        this.importJobRepository = importJobRepository;
        this.importFileService = importFileService;
        this.validationService = validationService;
    }

    @Override
    public String type() {
        return "import_validate";
    }

    @Override
    public void handle(String payloadJson) {
        try {
            JsonNode payload = objectMapper.readTree(payloadJson);
            UUID batchId = UUID.fromString(payload.get("batchId").asText());
            String objectKey = payload.get("objectKey").asText();
            log.info("开始校验批次 batchId={} objectKey={}", batchId, objectKey);
            try (InputStream in = importFileService.loadOriginal(objectKey)) {
                validationService.validate(batchId, in);
            }
        } catch (Exception ex) {
            log.error("校验任务失败 payload={}", payloadJson, ex);
            throw ex instanceof RuntimeException re ? re : new IllegalStateException(ex);
        }
    }
}