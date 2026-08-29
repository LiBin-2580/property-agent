package com.propertyagent.server.billing.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Collection 模块读取 billing 数据的只读端口（@NamedInterface）。
 *
 * <p>跨模块数据访问遵循 System Design §5.2：collection → billing.api，
 * 禁止直接访问 billing 内部 Mapper/Repository。</p>
 */
public interface CollectionBillingQueryService {

    /**
     * 未缴账单信息（最小字段集，供催缴扫描使用）。
     */
    record UnpaidBillInfo(
            UUID billId,
            UUID unitId,
            UUID ownerAccountId,
            String feeType,
            BigDecimal unpaidAmount,
            LocalDate dueDate,
            String status,
            String billNo
    ) {
    }

    /**
     * 查询指定 tenant/community 下所有未缴账单。
     */
    List<UnpaidBillInfo> findUnpaidBills(UUID tenantId, UUID communityId);

    /**
     * 查询单个账单（供催缴任务详情补充 billNo 等信息）。
     */
    Optional<UnpaidBillInfo> findBillForCollection(UUID tenantId, UUID billId);
}
