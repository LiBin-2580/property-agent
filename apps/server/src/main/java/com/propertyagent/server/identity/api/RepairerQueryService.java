package com.propertyagent.server.identity.api;

import java.util.List;
import java.util.UUID;

/** identity 对外暴露的维修人员资格查询，供 workorder 派单门禁使用。 */
public interface RepairerQueryService {
    boolean isActiveRepairer(UUID tenantId, UUID communityId, UUID repairerId);

    /** 查询全部启用的 ROLE-004 维修人员（id + displayName），供 Agent 派单候选。 */
    List<RepairerCandidate> listActiveRepairers(UUID tenantId, UUID communityId);

    record RepairerCandidate(UUID id, String name) {}
}
