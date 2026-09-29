package com.propertyagent.server.workorder.api;

import java.util.List;
import java.util.UUID;

/**
 * 批量派单异步任务载荷（WorkflowTask payload）。
 *
 * <p>载荷暂存逐项 reason 供 Worker 与既有 Retry 恢复，批次完成时由
 * {@link BatchAssignmentTaskPort#scrubAssignmentPayloads} 清除（ADR-018）；
 * 结构变更时递增 schemaVersion。</p>
 */
public record BatchAssignmentPayload(String schemaVersion, UUID batchId, List<BatchAssignmentItemCommand> items) { }
