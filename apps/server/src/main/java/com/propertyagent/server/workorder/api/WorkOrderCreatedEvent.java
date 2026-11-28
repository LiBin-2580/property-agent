package com.propertyagent.server.workorder.api;

import org.springframework.lang.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * 工单创建领域事件（Spring Modulith ApplicationEventPublisher 发布）。
 *
 * <p>M5 后续由 Agent Runtime 消费：classify-work-order → 自动派单或 L3 路由。</p>
 */
public record WorkOrderCreatedEvent(
        UUID tenantId,
        UUID communityId,
        UUID workOrderId,
        String no,
        @Nullable Instant attachmentDeadline
) {
    public WorkOrderCreatedEvent(UUID tenantId, UUID communityId, UUID workOrderId, String no) {
        this(tenantId, communityId, workOrderId, no, null);
    }
}
