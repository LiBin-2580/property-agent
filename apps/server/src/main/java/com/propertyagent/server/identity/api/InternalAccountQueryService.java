package com.propertyagent.server.identity.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 跨模块按可信范围读取内部账号的展示名和当前有效角色。 */
public interface InternalAccountQueryService {

    Map<UUID, String> findDisplayNames(UUID tenantId, Collection<UUID> accountIds);

    /** 当前仍启用、属于给定小区的账号有效角色；范围不匹配或已停用时返回空集。 */
    List<String> findActiveRolesInScope(UUID tenantId, UUID communityId, UUID accountId);
}
