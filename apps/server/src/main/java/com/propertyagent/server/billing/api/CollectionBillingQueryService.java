package com.propertyagent.server.billing.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Collection 模块读取 billing 数据的只读端口（@NamedInterface）。
 *
 * <p>跨模块数据读取必须经此接口，禁止 collection 直接引用 billing 内部 Mapper/Repository。</p>
 */
public interface CollectionBillingQueryService {

    List<UnpaidBillInfo> findUnpaidBills(UUID tenantId, UUID communityId);
    Optional<UnpaidBillInfo> findBillForCollection(UUID tenantId, UUID billId);

    record UnpaidBillInfo(
            UUID billId,
            UUID unitId,
            UUID ownerAccountId,
            String feeType,
            java.math.BigDecimal unpaidAmount,
            java.time.LocalDate dueDate,
            String status,
            String billNo
    ) { }
}
