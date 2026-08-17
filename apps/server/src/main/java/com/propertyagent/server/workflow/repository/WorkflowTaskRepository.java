package com.propertyagent.server.workflow.repository;

import com.propertyagent.server.workflow.domain.WorkflowTask;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 异步任务仓库（workflow 模块内部使用）。
 *
 * <p>领取语义见 {@link WorkflowTaskMapper#claimBatch}；所有更新走乐观状态条件
 * （status/lease_until 前置校验），保证并发 Worker 与崩溃重领安全（at-least-once）。</p>
 */
public interface WorkflowTaskRepository {

    /** 按 ID 查询任务。 */
    Optional<WorkflowTask> findById(UUID taskId);

    /** 领取一批任务并置 RUNNING（FOR UPDATE SKIP LOCKED，租约 30 秒默认由调用方传入）。 */
    List<WorkflowTask> claim(int limit, java.time.Instant now, java.time.Instant leaseEnd);

    /** 登记新任务（PENDING）。 */
    void insert(WorkflowTask task);

    /** 标记成功（仅当仍为 RUNNING，防重放二次成功）。 */
    int markSucceeded(UUID taskId, java.time.Instant now);

    /** 标记失败（仅当仍为 RUNNING）。 */
    int markFailed(UUID taskId, String error, java.time.Instant now);

    /** 按业务键查询（任务去重）。 */
    Optional<WorkflowTask> findByBusinessKey(String businessKey);
}