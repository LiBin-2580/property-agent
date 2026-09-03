package com.propertyagent.server.operations.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * 个人待办响应 DTO（M8-4b WorkItemPage items）。
 */
public record WorkItemBrief(
        UUID id,
        String type,
        String status,
        UUID objectId,
        String summary,
        UUID assignedToId,
        String assignedToName,
        String businessDomain,
        Instant dueAt,
        Instant createdAt
) {}
