package com.propertyagent.server.billing.repository;

import com.propertyagent.server.billing.domain.Bill;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 账单仓库（billing 边界内的数据访问契约）。
 */
public interface BillRepository {

    /**
     * 按租户和账单 ID 查询（selectList + LIMIT 1，P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor）。
     */
    Optional<Bill> findBill(UUID tenantId, UUID billId);

    /**
     * 按单元 ID 查询账单列表（P006-M4-2 BillSummaryQueryService 用）。
     *
     * @param tenantId 租户 ID
     * @param unitId   单元 ID
     * @return 账单列表（可能为空）
     */
    List<Bill> findByUnitId(UUID tenantId, UUID unitId);
}
