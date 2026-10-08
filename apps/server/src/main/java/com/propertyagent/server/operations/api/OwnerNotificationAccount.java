package com.propertyagent.server.operations.api;

import java.util.UUID;

/** 公告受众最小账号投影，不包含电话或认证字段。 */
public record OwnerNotificationAccount(UUID accountId, String contactName, String status) { }
