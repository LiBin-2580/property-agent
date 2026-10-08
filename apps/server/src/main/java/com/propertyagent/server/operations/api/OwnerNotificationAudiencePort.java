package com.propertyagent.server.operations.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 公告受众所需的楼栋归属和有效房屋绑定只读查询；实现位于 property。 */
public interface OwnerNotificationAudiencePort {
    List<UUID> eligibleAccountIds(UUID tenantId, UUID communityId, List<UUID> buildingIds, LocalDate today);
    List<UUID> eligibleExplicitAccountIds(UUID tenantId, UUID communityId, List<UUID> accountIds, LocalDate today);
    long countBuildings(UUID tenantId, UUID communityId, List<UUID> buildingIds);
}
