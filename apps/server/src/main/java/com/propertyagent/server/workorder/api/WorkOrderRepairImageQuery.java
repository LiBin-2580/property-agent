package com.propertyagent.server.workorder.api;

import java.util.List;
import java.util.UUID;

/** Image copies prepared for repair classification, without storage identifiers or metadata. */
public interface WorkOrderRepairImageQuery {
    List<Image> read(UUID tenantId, UUID communityId, UUID workOrderId);

    record Image(String mediaType, String base64Data) {
        @Override
        public String toString() {
            return "Image[mediaType=" + mediaType + "]";
        }
    }
}
