package com.propertyagent.server.workflow.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskHandler;
import com.propertyagent.server.workorder.api.BatchAssignmentExecutionPort;
import com.propertyagent.server.workorder.api.BatchAssignmentPayload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 异步执行已由 ROLE-001 授权登记的工单批量派单（P016-B01-C03）。
 *
 * <p>任务平台契约位于 workflow；批次状态读取与续跑通过
 * {@link BatchAssignmentExecutionPort} 回到 workorder 完成，依赖方向与
 * 既有的 workflow → workorder.api 一致（System Design §5.2，无模块环）。</p>
 */
@Component
public class BatchWorkOrderAssignmentTaskHandler implements TaskHandler {

    public static final String TASK_TYPE = "batch_work_order_assignment";
    public static final int MANUAL_RETRY_LIMIT = 3;

    private final ObjectMapper mapper;
    private final BatchAssignmentExecutionPort execution;

    public BatchWorkOrderAssignmentTaskHandler(ObjectMapper mapper, BatchAssignmentExecutionPort execution) {
        this.mapper = mapper;
        this.execution = execution;
    }

    @Override
    public String type() {
        return TASK_TYPE;
    }

    @Override
    public int manualRetryLimit() {
        return MANUAL_RETRY_LIMIT;
    }

    @Override
    @Transactional
    public void handle(String payloadJson) {
        String stage = "context";
        try {
            TenantContext worker = TenantContext.current();
            if (worker == null) throw new IllegalStateException("批量任务缺少可信租户上下文");
            stage = "payload";
            JsonNode payload = mapper.readTree(payloadJson);
            UUID batchId = UUID.fromString(payload.path("batchId").asText());
            stage = "batch_lookup";
            String status = execution.findBatchStatus(worker.tenantId(), worker.communityId(), batchId);
            if (payload.path("reasonScrubbed").asBoolean(false)) {
                if ("COMPLETED".equals(status)) return;
                throw new IllegalStateException("已清理载荷对应的批次尚未完成");
            }
            if ("COMPLETED".equals(status)) return;
            stage = "payload_decode";
            BatchAssignmentPayload command = mapper.treeToValue(payload, BatchAssignmentPayload.class);
            if (!"v1".equals(command.schemaVersion()) || command.items() == null
                    || !batchId.equals(command.batchId())) {
                throw new IllegalStateException("批量任务载荷结构无效");
            }
            stage = "resume";
            execution.resumeBatch(worker.tenantId(), worker.communityId(), batchId, command.items());
        } catch (Exception ex) {
            // WorkerDispatcher 会记录异常；丢弃原异常，避免 reason 随堆栈或错误消息泄漏。
            throw new IllegalStateException("批量派单任务执行失败 stage=" + stage
                    + " cause=" + ex.getClass().getSimpleName());
        }
    }
}
