package com.propertyagent.server.owner.api;

import java.util.UUID;

/**
 * 业主未读对话计数查询端口（owner.api，customerservice 实现）。
 */
public interface OwnerConversationSummaryQueryPort {
    long countUnreadByOwner(UUID tenantId, UUID ownerAccountId);
}
