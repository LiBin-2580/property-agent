package com.propertyagent.server.billing.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 客服账单摘要只读查询服务（@NamedInterface，供 agentQueryContext 工具调用）。
 *
 * <p>复用 M3 白名单逻辑（BillSummaryApplicationService 白名单裁剪），
 * paymentPromise/disputeStatus 恒 null。</p>
 */
public interface BillSummaryQueryService {

    /**
     * 按单元查询账单摘要列表。
     *
     * @param tenantId 租户 ID
     * @param unitId   单元 ID
     * @return 账单摘要列表（可能为空）
     */
    List<CustomerServiceBillSummary> listByUnit(UUID tenantId, UUID unitId);

    /**
     * 客服账单摘要（白名单裁剪后字段）。
     */
    record CustomerServiceBillSummary(
            UUID billId,
            String billNo,
            String feeType,
            BigDecimal unpaidAmount,
            BigDecimal paidAmount,
            Instant dueDate,
            String status
            // paymentPromise/disputeStatus 恒 null（M4 阶段）
    ) {
    }
}
