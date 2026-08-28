package com.propertyagent.server.workorder.api;
import java.time.Instant;
import java.util.UUID;
public record WorkOrderAssignmentPayload(UUID repairerId, Instant expectedCompletionAt, String recommendationReason) { }
