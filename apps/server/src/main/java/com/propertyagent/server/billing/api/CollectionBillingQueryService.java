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

    List<BillInfo> findUnpaidBills(UUID tenantId, UUID communityId);
    Optional<BillInfo> findBillForCollection(UUID tenantId, UUID billId);

    /**
     * 读取账单基础事实（不限状态），供人工建任务区分「不存在/跨域」与「存在但当前不可催缴」。
     */
    Optional<BillInfo> findBill(UUID tenantId, UUID billId);

    /** 在当前事务中按可信双域锁定账单，批量催缴必须先于房屋锁调用。 */
    Optional<BillInfo> findBillForCollectionForUpdate(UUID tenantId, UUID communityId, UUID billId);

    /** 账单事实；status 为当前账单状态，可催缴性由调用方按状态与未缴余额判定。 */
    record BillInfo(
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
