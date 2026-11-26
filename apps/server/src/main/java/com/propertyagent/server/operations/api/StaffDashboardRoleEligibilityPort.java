package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 运营看板只读工具的角色资格校验端口。
 *
 * <p>由 identity 实现，operations 只声明端口，保持模块单向依赖；用于内部工具在
 * TenantContext 之外复核账号当前仍持有指定角色。</p>
 */
public interface StaffDashboardRoleEligibilityPort {

    boolean hasActiveRole(UUID tenantId, UUID communityId, UUID accountId, String role);
}
