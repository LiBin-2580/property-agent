package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.application.AgentRuntimeOverviewService.Alert;
import com.propertyagent.server.agentbridge.application.AgentRuntimeOverviewService.Availability;
import com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.ActiveRuns;
import com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.AgentType;
import com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.DailyRun;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.AgentType.COLLECTION;
import static com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.AgentType.CUSTOMER_SERVICE;
import static com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.AgentType.WORK_ORDER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentRuntimeOverviewServiceTest {
    private static final Instant OBSERVED_AT = Instant.parse("2026-11-15T16:02:00Z");
    private static final List<DailyRun> DAYS = IntStream.rangeClosed(10, 16)
            .mapToObj(day -> new DailyRun(LocalDate.of(2026, 11, day), 0L))
            .toList();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID COMMUNITY = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();

    private final CurrentActorService actors = mock(CurrentActorService.class);
    private final RuntimeClient runtime = mock(RuntimeClient.class);
    private final AgentRuntimeOverviewService service = new AgentRuntimeOverviewService(actors, runtime, 20, 4, 75);

    @BeforeEach
    void bindScope() {
        TenantContext.set(new TenantContext(TENANT, COMMUNITY, ACTOR));
    }

    @AfterEach
    void clearScope() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @MethodSource("roleScopes")
    void requestsOnlyAuthorizedAgentTypesAndTrustedTenantScope(List<String> roles, List<AgentType> types) {
        withRoles(roles);
        when(runtime.readRuntimeOperationsSnapshot(any())).thenReturn(snapshot(types, 0L, 0L));

        var overview = service.getOverview();

        verify(runtime).readRuntimeOperationsSnapshot(
                new RuntimeOperationsSnapshot.Request(TENANT, COMMUNITY, types, 20, 75));
        assertEquals(types, overview.snapshot().agentTypes());
        assertEquals(new AgentRuntimeOverviewService.Thresholds(20, 4, 75), overview.thresholds());
        assertEquals(Availability.AVAILABLE, overview.availability());
        assertEquals(List.of(), overview.alerts());
    }

    static Stream<Arguments> roleScopes() {
        return Stream.of(
                Arguments.of(List.of("ROLE-001"), List.of(CUSTOMER_SERVICE, WORK_ORDER, COLLECTION)),
                Arguments.of(List.of("ROLE-002"), List.of(CUSTOMER_SERVICE)),
                Arguments.of(List.of("ROLE-003"), List.of(COLLECTION)),
                Arguments.of(List.of("ROLE-002", "ROLE-003"), List.of(CUSTOMER_SERVICE, COLLECTION)));
    }

    @Test
    void rejectsUnauthorizedOrMissingIdentityBeforeCallingRuntime() {
        withRoles(List.of("ROLE-004"));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(BusinessException.class, service::getOverview).getStatus());

        when(actors.currentInternalActor()).thenReturn(Optional.empty());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(BusinessException.class, service::getOverview).getStatus());

        withRoles(List.of("ROLE-001"));
        clearScope();
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(BusinessException.class, service::getOverview).getStatus());
        verifyNoInteractions(runtime);
    }

    @Test
    void raisesAlertsAtThresholdAndKeepsBelowThresholdEmpty() {
        withRoles(List.of("ROLE-003"));
        when(runtime.readRuntimeOperationsSnapshot(any()))
                .thenReturn(snapshot(List.of(COLLECTION), 3L, 0L), snapshot(List.of(COLLECTION), 4L, 1L));

        assertEquals(List.of(), service.getOverview().alerts());
        assertEquals(List.of(Alert.RECENT_FAILURE_LIMIT, Alert.RUNNING_AGE_LIMIT), service.getOverview().alerts());
    }

    @Test
    void unavailableRuntimeRetainsThresholdsAndReturnsNoSnapshot() {
        withRoles(List.of("ROLE-003"));
        when(runtime.readRuntimeOperationsSnapshot(any()))
                .thenThrow(new RuntimeUnavailableException("example private diagnostic"));

        assertUnavailable(service.getOverview());
    }

    @ParameterizedTest
    @MethodSource("malformedSnapshots")
    void malformedOrOverBroadRuntimeSnapshotsAreUnavailable(RuntimeOperationsSnapshot snapshot) {
        withRoles(List.of("ROLE-003"));
        when(runtime.readRuntimeOperationsSnapshot(any())).thenReturn(snapshot);

        assertUnavailable(service.getOverview());
    }

    static Stream<Arguments> malformedSnapshots() {
        var validCounts = new ActiveRuns(0L, 1L, 0L, 0L);
        return Stream.of(
                Arguments.of((RuntimeOperationsSnapshot) null),
                Arguments.of(snapshot(List.of(CUSTOMER_SERVICE, COLLECTION), 0L, 0L)),
                Arguments.of(snapshot(List.of(CUSTOMER_SERVICE), 0L, 0L)),
                Arguments.of(snapshot(List.of(COLLECTION), null, 0L)),
                Arguments.of(snapshot(List.of(COLLECTION), -1L, 0L)),
                Arguments.of(snapshot(List.of(COLLECTION), 0L, 2L)),
                Arguments.of(new RuntimeOperationsSnapshot(null, List.of(COLLECTION), validCounts, DAYS, 0L, 0L)),
                Arguments.of(new RuntimeOperationsSnapshot(OBSERVED_AT, List.of(COLLECTION),
                        new ActiveRuns(0L, 1L, null, 0L), DAYS, 0L, 0L)),
                Arguments.of(new RuntimeOperationsSnapshot(OBSERVED_AT, List.of(COLLECTION), validCounts,
                        DAYS.subList(0, 6), 0L, 0L)),
                Arguments.of(new RuntimeOperationsSnapshot(OBSERVED_AT.minusSeconds(86400), List.of(COLLECTION),
                        validCounts, DAYS, 0L, 0L)));
    }

    @Test
    void validatesThresholdConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new AgentRuntimeOverviewService.Thresholds(0, 3, 60));
        assertThrows(IllegalArgumentException.class, () -> new AgentRuntimeOverviewService.Thresholds(1441, 3, 60));
        assertThrows(IllegalArgumentException.class, () -> new AgentRuntimeOverviewService.Thresholds(15, 0, 60));
        assertThrows(IllegalArgumentException.class, () -> new AgentRuntimeOverviewService.Thresholds(15, 3, 0));
        assertThrows(IllegalArgumentException.class, () -> new AgentRuntimeOverviewService.Thresholds(15, 3, 86401));
    }

    private void withRoles(List<String> roles) {
        when(actors.currentInternalActor())
                .thenReturn(Optional.of(new CurrentActorService.InternalActor(ACTOR, "验收账号", roles)));
    }

    private static RuntimeOperationsSnapshot snapshot(List<AgentType> types, Long failures, long longRunning) {
        return new RuntimeOperationsSnapshot(OBSERVED_AT, types, new ActiveRuns(0L, 1L, 0L, 0L), DAYS,
                failures, longRunning);
    }

    private static void assertUnavailable(AgentRuntimeOverviewService.Overview overview) {
        assertEquals(Availability.UNAVAILABLE, overview.availability());
        assertEquals(new AgentRuntimeOverviewService.Thresholds(20, 4, 75), overview.thresholds());
        assertNull(overview.snapshot());
        assertEquals(List.of(Alert.RUNTIME_UNAVAILABLE), overview.alerts());
    }
}
