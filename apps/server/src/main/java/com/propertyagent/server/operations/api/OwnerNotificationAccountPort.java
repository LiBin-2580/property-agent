package com.propertyagent.server.operations.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 公告预览需要的账号状态和展示名；实现位于 identity，不暴露手机号。 */
public interface OwnerNotificationAccountPort {
    Map<UUID, OwnerNotificationAccount> findAccounts(UUID tenantId, List<UUID> accountIds);
}
