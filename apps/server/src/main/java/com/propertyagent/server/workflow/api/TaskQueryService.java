package com.propertyagent.server.workflow.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 异步任务公开查询服务（P003-M2-3 扩展：批次响应 taskId 来自最近一次校验任务）。
 *
 * <p>importjob 经此接口查询任务状态（202 轮询的资源引用），不直查 workflow_task 表。</p>
 */
public interface TaskQueryService {

    /** 任务摘要（契约 ImportBatchResponse.taskId 为长任务资源）。 */
    record TaskBrief(UUID taskId, String type, String status) {
    }

    /** 按业务键查询最近一次任务（business_key 批次 ID；无任务返回 empty）。 */
    Optional<TaskBrief> findLatestByBusinessKey(UUID tenantId, String businessKey);
}