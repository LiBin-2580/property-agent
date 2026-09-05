package com.propertyagent.server.operations.api;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Dashboard 查询上下文（M8-4d）。
 *
 * @param tenantId      租户 ID
 * @param communityId   小区 ID
 * @param operatorId    操作者 ID
 * @param roles         角色集合
 * @param allowedDomains 允许的业务域集合（null = 全域）
 */
public record DashboardContext(
        UUID tenantId,
        UUID communityId,
        UUID operatorId,
        Set<String> roles,
        Set<String> allowedDomains
) {}
