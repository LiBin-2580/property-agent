package com.propertyagent.server.workflow.application;

import com.propertyagent.server.workflow.api.TaskEnqueueService;
import com.propertyagent.server.workflow.api.WorkflowTaskPayloadRetentionService;
import com.propertyagent.server.workorder.api.BatchAssignmentTaskPort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 批量派单任务平台端口实现（workorder.api 声明，workflow 提供，P016-B01-C03）。
 *
 * <p>入队复用 {@link TaskEnqueueService}（与 workorder 的批次登记同一业务事务），
 * payload 清理复用窄范围 {@link WorkflowTaskPayloadRetentionService}；
 * workorder 不直接引用 workflow.api。</p>
 */
@Component
public class BatchAssignmentTaskPortAdapter implements BatchAssignmentTaskPort {

    private final TaskEnqueueService taskEnqueueService;
    private final WorkflowTaskPayloadRetentionService payloadRetentionService;

    public BatchAssignmentTaskPortAdapter(TaskEnqueueService taskEnqueueService,
            WorkflowTaskPayloadRetentionService payloadRetentionService) {
        this.taskEnqueueService = taskEnqueueService;
        this.payloadRetentionService = payloadRetentionService;
    }

    @Override
    @Transactional
    public void enqueueAssignmentTask(UUID batchId, String payloadJson) {
        taskEnqueueService.enqueue(BatchWorkOrderAssignmentTaskHandler.TASK_TYPE, payloadJson, batchId.toString());
    }

    @Override
    @Transactional
    public int scrubAssignmentPayloads(UUID tenantId, UUID communityId, UUID batchId) {
        return payloadRetentionService.scrubBatchAssignmentPayloads(tenantId, communityId, batchId);
    }
}
