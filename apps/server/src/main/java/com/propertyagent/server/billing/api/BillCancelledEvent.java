package com.propertyagent.server.billing.api;

import java.util.UUID;

/**
 * 账单取消领域事件（Spring Modulith ApplicationEventPublisher 发布）。
 *
 * <p>M7 collection 模块消费：取消关联催缴任务 + 失效催缴函审批。</p>
 */
public record BillCancelledEvent(
        UUID tenantId,
        UUID communityId,
        UUID billId
) {
}
