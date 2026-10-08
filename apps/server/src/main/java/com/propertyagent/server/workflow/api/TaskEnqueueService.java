package com.propertyagent.server.workflow.api;

import java.util.UUID;
import java.time.Instant;

/**
 * 异步任务执行骨架（System Design §10，ADR-010，P003 决策 2 最小集）。
 *
 * <p><strong>职责边界（P003-M2-3 假设 4）</strong>：本接口描述的是
 * <em>异步任务执行</em>，不是 System Design §5.2 规则 3 的"单事务跨模块动作"。
 * 业务模块登记任务 → WorkerDispatcher 按 {@link #type()} 路由到对应
 * {@link TaskHandler} 执行；定时调度、重试退避（RETRY_WAIT/CANCELLED）按
 * Delivery Plan 在 M5 及后续里程碑建立，本里程碑不提供。</p>
 *
 * <p>投递语义 at-least-once：执行前 Worker 已领取任务并置 RUNNING，
 * 崩溃后租约过期可重领；handler 业务副作用必须自身幂等（System Design §10.2）。</p>
 */
public interface TaskEnqueueService {

    /**
     * 登记一个待执行任务（PENDING），并返回任务 ID。
     *
     * <p>必须在业务事务内调用（与业务事实同事务写入，System Design §10.3）；
     * tenant/community 取自当前可信上下文，Worker 执行时据此重建 RLS 上下文。</p>
     *
     * @param type        任务类型（与 {@link TaskHandler#type()} 匹配，如 import_validate）
     * @param payloadJson 任务载荷 JSON（业务模块自定结构，登记后不再校验）
     * @param businessKey 业务唯一键（如批次 ID；同键重复登记由调用方保证幂等）
     */
    UUID enqueue(String type, String payloadJson, String businessKey);
    UUID enqueueAt(String type, String payloadJson, String businessKey, Instant availableAt);
    UUID enqueueWithAttempts(String type, String payloadJson, String businessKey, int maxAttempts);
}
