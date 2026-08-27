package com.propertyagent.server.identity.api;

import java.util.UUID;

/** identity 对外暴露的维修人员资格查询，供 workorder 派单门禁使用。 */
public interface RepairerQueryService {
    boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID repairerId);
}
