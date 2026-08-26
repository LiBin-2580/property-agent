package com.propertyagent.server.identity.api;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** 跨模块读取内部账号展示名的最小只读能力。 */
public interface InternalAccountQueryService {

    Map<UUID, String> findDisplayNames(UUID tenantId, Collection<UUID> accountIds);
}
