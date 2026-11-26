package com.propertyagent.server.collection.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface StaffCollectionTaskQuery {
    record Task(UUID billId, String status, int stage, Instant nextActionAt) {}

    record Matches(long total, List<Task> items) {}

    /** Null billIds means a deliberate whole-community query. */
    Matches list(List<UUID> billIds, String status);
}
