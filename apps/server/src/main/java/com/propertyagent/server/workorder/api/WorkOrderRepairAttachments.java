package com.propertyagent.server.workorder.api;

import java.util.List;
import java.util.UUID;

/** Immutable image selection for the scoped repair-classification pipeline. */
public interface WorkOrderRepairAttachments {
    List<UUID> resolvedIds(UUID tenantId, UUID communityId, UUID workOrderId);
}
