package com.propertyagent.server.owner.api;

import java.util.List;
import java.util.UUID;

/**
 * 业主进行中报修计数查询端口（owner.api，workorder 实现）。
 */
public interface OwnerWorkOrderSummaryQueryPort {
    long countByStatus(UUID tenantId, List<UUID> unitIds, String status);
}
