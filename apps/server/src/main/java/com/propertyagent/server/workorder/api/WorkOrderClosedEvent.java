package com.propertyagent.server.workorder.api;

import java.util.UUID;

/**
 * 工单验收关闭领域事件（Spring Modulith ApplicationEventPublisher 发布）。
 *
 * <p>M7 由 collection 模块消费：将关联的 OPEN 争议标记为 SERVICE_RESOLVED。</p>
 */
public record WorkOrderClosedEvent(
        UUID tenantId,
        UUID communityId,
        UUID workOrderId,
        UUID unitId
) {
}
