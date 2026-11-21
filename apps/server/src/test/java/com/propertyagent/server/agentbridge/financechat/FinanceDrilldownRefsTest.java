package com.propertyagent.server.agentbridge.financechat;

import static org.junit.jupiter.api.Assertions.*;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

class FinanceDrilldownRefsTest {
    private final Instant now = Instant.parse("2026-04-20T08:00:00Z");
    private final String secret = UUID.randomUUID().toString();
    private final TenantContext owner =
            new TenantContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final UUID turn = UUID.randomUUID(),
            payer = UUID.randomUUID(),
            bill = UUID.randomUUID(),
            binding = UUID.randomUUID();
    private final FinanceDrilldownRefs.Scope scope =
            new FinanceDrilldownRefs.Scope(owner, turn, "session-a");

    FinanceDrilldownRefs at(Instant instant, String secret) {
        return new FinanceDrilldownRefs(Clock.fixed(instant, ZoneOffset.UTC), secret);
    }

    @Test
    void referencesArePurposeScopeSessionAndTimeBound() {
        var issuer = at(now, secret);
        String group = issuer.group(scope, payer);
        String choice = issuer.choice(scope, payer, bill, 12, binding);
        assertNotEquals(group, issuer.group(scope, payer));
        var otherReplica = at(now.plusSeconds(599), secret);
        assertEquals(payer, otherReplica.openGroup(scope, group));
        assertEquals(
                new FinanceDrilldownRefs.Choice(payer, bill, 12, binding),
                otherReplica.openChoice(scope, choice));
        for (var invalidScope :
                new FinanceDrilldownRefs.Scope[] {
                    new FinanceDrilldownRefs.Scope(owner, turn, "new-session"),
                    new FinanceDrilldownRefs.Scope(owner, UUID.randomUUID(), "session-a"),
                    new FinanceDrilldownRefs.Scope(
                            new TenantContext(
                                    owner.tenantId(), owner.communityId(), UUID.randomUUID()),
                            turn,
                            "session-a")
                })
            assertThrows(BusinessException.class, () -> issuer.openGroup(invalidScope, group));
        assertThrows(BusinessException.class, () -> issuer.openGroup(scope, choice));
        assertThrows(BusinessException.class, () -> issuer.openChoice(scope, group));
        assertThrows(
                BusinessException.class,
                () -> at(now.plusSeconds(600), secret).openGroup(scope, group));
        assertThrows(
                BusinessException.class,
                () -> at(now, UUID.randomUUID().toString()).openChoice(scope, choice));
        assertThrows(BusinessException.class, () -> issuer.openChoice(scope, "!" + choice));
        assertThrows(
                BusinessException.class, () -> at(now, "dev-placeholder-key").group(scope, payer));
    }
}
