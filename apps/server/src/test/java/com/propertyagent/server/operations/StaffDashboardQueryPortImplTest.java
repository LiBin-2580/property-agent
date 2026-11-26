package com.propertyagent.server.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.propertyagent.server.operations.api.StaffDashboardQueryPort;
import com.propertyagent.server.operations.api.StaffDashboardRoleEligibilityPort;
import com.propertyagent.server.operations.application.DashboardOperationsService;
import com.propertyagent.server.operations.application.DashboardQueryService;
import com.propertyagent.server.operations.application.StaffDashboardQueryPortImpl;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

class StaffDashboardQueryPortImplTest {

    @Test
    void inactiveRoleDeniesDashboardBeforeQuerying() {
        DashboardQueryService summary = mock(DashboardQueryService.class);
        DashboardOperationsService operations = mock(DashboardOperationsService.class);
        StaffDashboardRoleEligibilityPort roles = mock(StaffDashboardRoleEligibilityPort.class);
        StaffDashboardQueryPort port =
                new StaffDashboardQueryPortImpl(summary, operations, roles);
        UUID tenant = UUID.randomUUID(), community = UUID.randomUUID(), actor = UUID.randomUUID();
        when(roles.hasActiveRole(tenant, community, actor, "ROLE-001")).thenReturn(false);

        try (var ignored = TenantContext.bind(new TenantContext(tenant, community, actor))) {
            var denied =
                    assertThrows(
                            BusinessException.class,
                            () -> port.queryOverview(Set.of("ROLE-001"), actor, false));
            assertEquals(403, denied.getStatus().value());
            assertEquals("TOOL_DENIED", denied.getCode());
        }
        verifyNoInteractions(summary, operations);
    }
}
