package com.propertyagent.server.operations.api;

import java.util.UUID;

/** workflow 在公告创建事务中登记三次上限的轻量任务。 */
public interface OwnerNotificationTaskPort {
    void enqueue(UUID batchId);
}
