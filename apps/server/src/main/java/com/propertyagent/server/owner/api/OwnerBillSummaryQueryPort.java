package com.propertyagent.server.owner.api;

import java.util.List;
import java.util.UUID;

/**
 * 业主欠费账单计数查询端口（owner.api，billing 实现）。
 */
public interface OwnerBillSummaryQueryPort {
    long countByStatus(UUID tenantId, List<UUID> unitIds, String status);
}
