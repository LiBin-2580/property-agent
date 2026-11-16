package com.propertyagent.server.operations.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

public record DashboardOperationsResponse(Instant asOf, Health health, List<Fact> facts, Activity activity) {

    public enum Health { ATTENTION, NO_ALERT, UNAVAILABLE }

    public enum Metric {
        PENDING_WORK_ITEMS, OVERDUE_WORK_ORDERS, PENDING_APPROVALS, ACTIVE_DISPUTES, PAUSED_AGENTS, ARREARS_BILLS
    }

    public record Fact(Metric metric, @JsonInclude(JsonInclude.Include.ALWAYS) Integer count) {}

    public enum ActivityStatus { AVAILABLE, UNAVAILABLE }

    public record Activity(ActivityStatus status, List<ActivityItem> items) {}

    public record ActivityItem(String type, Instant occurredAt) {}
}
