package com.propertyagent.server.workorder.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 批量派单逐项执行命令（P016-B01-C03）。
 *
 * <p>字段顺序与 HTTP 契约的项结构一致，保证登记与恢复计算出的逐项请求哈希稳定；
 * 作为跨模块载荷载体，避免 workflow 依赖 workorder 内部 DTO。</p>
 */
public record BatchAssignmentItemCommand(UUID workOrderId, String version, String itemIdempotencyKey,
        String reason, Instant expectedCompletionAt) { }
