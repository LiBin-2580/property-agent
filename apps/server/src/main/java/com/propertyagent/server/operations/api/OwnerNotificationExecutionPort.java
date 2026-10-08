package com.propertyagent.server.operations.api;

import java.util.UUID;

/** workflow 只通过此端口执行或终结公告批次。 */
public interface OwnerNotificationExecutionPort {
    void process(UUID tenantId, UUID communityId, UUID batchId);
    boolean completed(UUID tenantId, UUID communityId, UUID batchId);
    void interrupt(UUID tenantId, UUID communityId, UUID batchId);
}
