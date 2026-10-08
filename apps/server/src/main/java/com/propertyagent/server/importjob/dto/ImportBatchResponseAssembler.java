package com.propertyagent.server.importjob.dto;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.importjob.domain.ImportBatch;

import java.util.UUID;

/**
 * ImportBatchResponse 组装（契约 ImportBatchResponse；summary 为批次 JSONB）。
 *
 * <p>taskId 来自 workflow.api 任务查询（批次最近一次校验任务，202 轮询资源）；
 * 幂等快照与各端点响应共用本组装器，保证重放结果与首次一致。</p>
 */
public final class ImportBatchResponseAssembler {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ImportBatchResponseAssembler() {
    }

    public static ImportBatchResponse from(ImportBatch batch, UUID taskId) {
        return new ImportBatchResponse(
                batch.getId(),
                batch.getFileName(),
                batch.getTemplateVersion(),
                batch.getStatus(),
                batch.getTotalRows(),
                batch.getValidRows(),
                batch.getErrorCount(),
                parseSummary(batch.getSummary()),
                taskId,
                batch.getCreatedAt(),
                batch.getConfirmedAt());
    }

    private static ImportBatchResponse.ImportSummary parseSummary(String summaryJson) {
        try {
            JsonNode node = MAPPER.readTree(summaryJson == null ? "{}" : summaryJson);
            return new ImportBatchResponse.ImportSummary(
                    node.path("created").asInt(0),
                    node.path("updated").asInt(0),
                    node.path("conflicts").asInt(0));
        } catch (Exception ex) {
            return new ImportBatchResponse.ImportSummary(0, 0, 0);
        }
    }

    /** 解析批次 summary JSONB 为既有汇总（历史列表白名单条目与单批响应共用同一解析）。 */
    public static ImportBatchResponse.ImportSummary parseSummaryShared(String summaryJson) {
        return parseSummary(summaryJson);
    }
}