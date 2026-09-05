package com.propertyagent.server.owner.dto;

public record OwnerDashboardSummary(
        long outstandingBillCount,
        long activeWorkOrderCount,
        long unreadMessageCount
) {}
