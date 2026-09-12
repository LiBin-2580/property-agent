package com.propertyagent.server.approval.api;

import java.util.UUID;

/** 审批非执行终态事件；目标模块在同一事务内恢复自己的可重试状态。 */
public record ApprovalTerminalEvent(
        UUID tenantId,
        UUID communityId,
        String actionType,
        UUID targetId,
        String status) {
}
