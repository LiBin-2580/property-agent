package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.operations.api.TaskRuntimeStatusPort.Availability;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort.ReadRequest;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort.RunStatus;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort.RuntimeStatus;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort.Snapshot;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentRunRuntimeStatusPortTest {

    private static final ReadRequest REQUEST = new ReadRequest(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "COLLECTION");
    private static final Instant CREATED = Instant.parse("2026-11-15T16:00:00Z");
    private static final Instant UPDATED = CREATED.plusSeconds(1);
    private static final Instant OBSERVED = UPDATED.plusSeconds(1);

    private final RuntimeClient client = mock(RuntimeClient.class);
    private final AgentRunRuntimeStatusPort port = new AgentRunRuntimeStatusPort(client);

    @Test
    void returnsAuthorizedValidSnapshotUnchanged() {
        var snapshot = new Snapshot(RunStatus.RUNNING, CREATED, UPDATED, OBSERVED);
        when(client.readRuntimeRunStatus(REQUEST)).thenReturn(Optional.of(snapshot));
        assertEquals(new RuntimeStatus(Availability.AVAILABLE, snapshot), port.read(REQUEST));
    }

    @Test
    void acceptsDatabaseObservationSlightlyBeforeRuntimeUpdateDueToClockSkew() {
        var snapshot = new Snapshot(RunStatus.RUNNING, CREATED, UPDATED, UPDATED.minusMillis(200));
        when(client.readRuntimeRunStatus(REQUEST)).thenReturn(Optional.of(snapshot));
        assertEquals(new RuntimeStatus(Availability.AVAILABLE, snapshot), port.read(REQUEST));
    }

    @Test
    void returnsNotRecordedOnlyForMissingRuntimeRow() {
        when(client.readRuntimeRunStatus(REQUEST)).thenReturn(Optional.empty());
        assertEquals(new RuntimeStatus(Availability.NOT_RECORDED, null), port.read(REQUEST));
    }

    @Test
    void rejectsInvalidTimelineAndMissingFieldsWithoutFallbackData() {
        when(client.readRuntimeRunStatus(REQUEST)).thenReturn(
                Optional.of(new Snapshot(RunStatus.RUNNING, UPDATED, CREATED, OBSERVED)),
                Optional.of(new Snapshot(RunStatus.RUNNING, CREATED, UPDATED, null)),
                Optional.of(new Snapshot(null, CREATED, UPDATED, OBSERVED)),
                Optional.of(new Snapshot(RunStatus.QUEUED, CREATED, null, OBSERVED)));
        for (int i = 0; i < 4; i++) {
            assertEquals(new RuntimeStatus(Availability.UNAVAILABLE, null), port.read(REQUEST));
        }
    }

    @Test
    void keepsFailuresOpaqueAndSkipsUnsupportedTypes() {
        var unsupported = new ReadRequest(
                REQUEST.runId(), REQUEST.tenantId(), REQUEST.communityId(), "UNKNOWN");
        assertEquals(new RuntimeStatus(Availability.UNAVAILABLE, null), port.read(unsupported));
        verifyNoInteractions(client);

        when(client.readRuntimeRunStatus(REQUEST)).thenThrow(new RuntimeUnavailableException("private Runtime error"));
        assertEquals(new RuntimeStatus(Availability.UNAVAILABLE, null), port.read(REQUEST));
    }
}
