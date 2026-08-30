package com.propertyagent.server.billing.api;

import java.util.UUID;

/**
 * 账单缴清领域事件（Spring Modulith ApplicationEventPublisher 发布）。
 *
 * <p>M7 collection 模块消费：完成关联催缴任务 + 履行缴费承诺。</p>
 */
public record BillPaidEvent(
        UUID tenantId,
        UUID communityId,
        UUID billId
) {
}
