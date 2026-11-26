package com.propertyagent.server.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.propertyagent.server.billing.api.StaffBillingQueryPort;
import com.propertyagent.server.billing.application.BillingApplicationService;
import com.propertyagent.server.billing.application.ChargeStandardAdjustmentService;
import com.propertyagent.server.billing.application.StaffBillingQueryPortImpl;
import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class StaffBillingQueryPortImplTest {

    @Test
    void revokedActiveRoleDeniesReadsBeforeBillingQueries() {
        BillingApplicationService billing = mock(BillingApplicationService.class);
        ChargeStandardAdjustmentService adjustments = mock(ChargeStandardAdjustmentService.class);
        InternalAccountQueryService accounts = mock(InternalAccountQueryService.class);
        StaffBillingQueryPort port =
                new StaffBillingQueryPortImpl(billing, adjustments, accounts);
        UUID tenant = UUID.randomUUID(), community = UUID.randomUUID(), actor = UUID.randomUUID();
        when(accounts.findActiveRolesInScope(tenant, community, actor)).thenReturn(List.of());

        try (var ignored = TenantContext.bind(new TenantContext(tenant, community, actor))) {
            var denied =
                    assertThrows(
                            BusinessException.class,
                            () ->
                                    port.queryChargeStandards(
                                            Set.of("ROLE-003"), actor, null, null, false));
            assertEquals(403, denied.getStatus().value());
            assertEquals("TOOL_DENIED", denied.getCode());
        }
        verifyNoInteractions(billing, adjustments);
    }
}
