package com.propertyagent.server.workorder.api;

import java.util.UUID;

/**
 * workorder 定义、workflow 实现的批量派单任务平台端口（P016-B01-C03）。
 *
 * <p>workorder 只声明"登记异步任务"与"批次完成后清理 payload"的业务需求，
 * 由 workflow 用自身任务基础设施（workflow_task/WorkerDispatcher）实现。
 * 依赖方向保持 workflow → workorder.api 单向，避免与 workflow 既有的
 * workorder.api 依赖形成模块环（System Design §5.2）。</p>
 */
public interface BatchAssignmentTaskPort {

    /**
     * 在当前业务事务内登记批量派单任务，租户/社区取当前可信上下文。
     *
     * @param batchId     批次 ID（同时作为任务 businessKey 与 correlationId）
     * @param payloadJson {@link BatchAssignmentPayload} 的 JSON 载荷
     */
    void enqueueAssignmentTask(UUID batchId, String payloadJson);

    /**
     * 批次完成后按 correlationId 清理该批全部原始与 Retry 任务 payload。
     *
     * @return 受影响的任务行数
     */
    int scrubAssignmentPayloads(UUID tenantId, UUID communityId, UUID batchId);
}
