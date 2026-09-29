package com.propertyagent.server.workflow.api;

/**
 * 任务执行处理器（WorkerDispatcher 按任务 type 路由到实现）。
 *
 * <p>由业务模块实现并注册为 Spring Bean；worker 模块通过
 * {@code Map<String, TaskHandler>} 收集全部实现，不反向依赖业务模块类型
 * （Spring Modulith 依赖方向：业务模块 → workflow.api）。</p>
 *
 * <p>执行语义：Worker 已重建租户上下文（task.tenant_id/community_id），
 * handler 内可按业务事务操作；抛异常视为任务失败（FAILED，最小集无退避）。</p>
 */
public interface TaskHandler {

    /** 返回本处理器负责的任务类型（与 {@code TaskEnqueueService#enqueue} 的 type 一致）。 */
    String type();

    /** 允许超过该 WorkflowTask 自动上限后的人工 Retry 次数；默认不允许。 */
    default int manualRetryLimit() { return 0; }

    /** 执行任务。payloadJson 为登记时的原始载荷 JSON。 */
    void handle(String payloadJson);
}
