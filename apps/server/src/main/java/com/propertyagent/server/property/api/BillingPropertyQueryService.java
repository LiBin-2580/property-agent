package com.propertyagent.server.property.api;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 账单模块所需的房屋与缴费责任人只读能力（P005-M6）。
 */
public interface BillingPropertyQueryService {

    /** 返回全部房屋或指定房屋集合，并附当前主要缴费责任人。 */
    List<UnitBillingBrief> listUnits(UUID tenantId, Collection<UUID> unitIds);

    /** Current primary owner account per requested unit, within the caller's scoped transaction. */
    Map<UUID, UUID> primaryPayers(UUID tenantId, Collection<UUID> unitIds);

    /** Unit to current primary binding row, restricted to the specified payer. */
    Map<UUID, UUID> primaryBindingIds(UUID tenantId, Collection<UUID> unitIds, UUID payerId);

    /** 返回指定业主账号当前有效绑定的房屋。 */
    List<OwnerUnitAccess> listOwnerUnits(UUID tenantId, UUID ownerAccountId);

    record UnitBillingBrief(UUID unitId, String unitName, BigDecimal area,
                            UUID primaryPayerId, String primaryPayerName) {
    }

    record OwnerUnitAccess(UUID unitId, String unitName, boolean primaryPayer) {
    }
}

