package com.propertyagent.server.approval.api;

import java.time.Instant;
import java.util.UUID;

public record WorkOrderAssignmentPayload(UUID repairerId, Instant expectedCompletionAt,
        String recommendationReason) { }
