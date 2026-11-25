package com.propertyagent.server.workorder.api;

import java.util.UUID;

/** Resolves an expired owner upload window in the current worker scope. */
public interface WorkOrderAttachmentTimeout {
    void expire(UUID workOrderId);
}
