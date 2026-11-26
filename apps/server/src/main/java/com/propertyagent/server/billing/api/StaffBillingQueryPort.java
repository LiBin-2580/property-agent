package com.propertyagent.server.billing.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 财务只读明细端口（面向 agentbridge 工作对话，遵循 Spring Modulith 模块暴露规范）。
 *
 * <p>仅返回白名单摘要，不暴露业主、房号、单元、账单内部 ID、付款凭据、操作人或审批人。
 * 写动作（开票、收款、退款、冲减、取消、调价、停用、导入）不在此端口暴露。</p>
 */
public interface StaffBillingQueryPort {

    record Bill(
            String billNo,
            String feeType,
            LocalDate periodStart,
            LocalDate periodEnd,
            String amount,
            String paidAmount,
            String unpaidAmount,
            LocalDate dueDate,
            String status) {}

    record BillResult(long total, List<Bill> items) {}

    record ArrearsStageCounts(long days1To6, long days7To14, long days15To29, long days30Plus) {}

    record ArrearsItem(
            String billNo,
            String feeType,
            LocalDate dueDate,
            String unpaidAmount,
            int arrearsDays) {}

    record ArrearsResult(
            LocalDate asOfDate, long total, ArrearsStageCounts stageCounts, List<ArrearsItem> items) {}

    record ChargeStandard(
            String standardName,
            String feeType,
            String unitPrice,
            String billingPeriod,
            String status,
            LocalDate effectiveFrom,
            LocalDate effectiveTo) {}

    record ChargeStandardHistory(
            String standardName,
            String feeType,
            String oldUnitPrice,
            String newUnitPrice,
            LocalDate effectiveFrom,
            Instant createdAt) {}

    record ChargeStandardResult(
            long total,
            List<ChargeStandard> items,
            List<ChargeStandardHistory> history,
            boolean historyTruncated) {}

    BillResult queryBills(
            Set<String> roles,
            UUID operatorId,
            String feeType,
            String status,
            LocalDate periodStart,
            LocalDate periodEnd);

    ArrearsResult queryArrears(Set<String> roles, UUID operatorId, String feeType);

    ChargeStandardResult queryChargeStandards(
            Set<String> roles, UUID operatorId, String feeType, String status, boolean includeHistory);
}
