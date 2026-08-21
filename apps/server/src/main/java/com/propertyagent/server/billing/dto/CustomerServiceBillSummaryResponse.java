package com.propertyagent.server.billing.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * 客服账单摘要响应（契约 CustomerServiceBillSummary，AC-031 字段级授权）。
 *
 * <p>字段与契约一一对应，白名单精确相等（13 个字段）：
 * billId、unitName、feeType、periodStart、periodEnd、amount、paidAmount、
 * unpaidAmount、dueDate、status、arrearsDays、paymentPromise、disputeStatus；
 * 不含付款方式、凭据、冲销与财务内部备注（FR-CS-010）；
 * paymentPromise/disputeStatus M3 恒 null（假设 6，M7 接线）。</p>
 */
public record CustomerServiceBillSummaryResponse(
        UUID billId,
        String unitName,
        String feeType,
        LocalDate periodStart,
        LocalDate periodEnd,
        String amount,
        String paidAmount,
        String unpaidAmount,
        LocalDate dueDate,
        String status,
        Integer arrearsDays,
        Object paymentPromise,
        Object disputeStatus
) {
}
