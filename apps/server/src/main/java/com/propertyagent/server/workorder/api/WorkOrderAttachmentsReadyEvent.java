package com.propertyagent.server.workorder.api;

import java.util.UUID;

/** Owner attachment selection is resolved and this work order can enter classification. */
public record WorkOrderAttachmentsReadyEvent(UUID tenantId, UUID communityId, UUID workOrderId) {
}
