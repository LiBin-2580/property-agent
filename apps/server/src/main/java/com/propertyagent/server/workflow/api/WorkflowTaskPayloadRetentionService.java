package com.propertyagent.server.workflow.api;

import java.util.UUID;

/** 工作流载荷保留期端口；业务模块不得直接访问 workflow_task 表。 */
public interface WorkflowTaskPayloadRetentionService {

    /** 在调用方事务内擦除指定批次的所有原始与 Retry 任务敏感载荷。 */
    int scrubBatchAssignmentPayloads(UUID tenantId, UUID communityId, UUID batchId);
}
