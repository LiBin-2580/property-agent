package com.propertyagent.server.identity;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerUnitQueryService;
import com.propertyagent.server.identity.application.OwnerAccountApplicationService;
import com.propertyagent.server.identity.domain.OwnerAccount;
import com.propertyagent.server.identity.repository.OwnerAccountRepository;
import com.propertyagent.server.identity.session.InternalSessionManager;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OwnerAccountApplicationServiceTest {

    @Test
    void listOwnerAccountsLoadsBindingsForTheWholePageOnce() {
        UUID tenantId = UUID.randomUUID();
        UUID communityId = UUID.randomUUID();
        OwnerAccount first = account(tenantId, communityId, "13800000001");
        OwnerAccount second = account(tenantId, communityId, "13800000002");
        OwnerAccountRepository repository = mock(OwnerAccountRepository.class);
        OwnerUnitQueryService unitQuery = mock(OwnerUnitQueryService.class);
        when(repository.list(tenantId, null, 0, 20)).thenReturn(List.of(first, second));
        when(repository.count(tenantId, null)).thenReturn(2L);
        when(repository.findBriefs(tenantId, List.of(first.getId(), second.getId()))).thenReturn(Map.of(
                first.getId(), brief(first, "业主甲"),
                second.getId(), brief(second, "业主乙")));
        when(unitQuery.listBoundUnitsByOwnerAccountIds(
                tenantId, List.of(first.getId(), second.getId()))).thenReturn(Map.of(
                first.getId(), List.of(boundUnit()),
                second.getId(), List.of()));
        OwnerAccountApplicationService service = new OwnerAccountApplicationService(
                repository,
                mock(PasswordEncoder.class),
                mock(InternalSessionManager.class),
                mock(JdbcTemplate.class),
                unitQuery,
                Clock.systemUTC(),
                tenantId,
                communityId);

        try (TenantContext.Scope ignored = TenantContext.bind(
                new TenantContext(tenantId, communityId, UUID.randomUUID()))) {
            var page = service.listOwnerAccounts(null, 0, 20);
            assertEquals(2, page.items().size());
            assertEquals(1, page.items().get(0).units().size());
        }

        verify(unitQuery).listBoundUnitsByOwnerAccountIds(
                tenantId, List.of(first.getId(), second.getId()));
        verify(unitQuery, never()).listBoundUnits(any(), any(UUID.class));
    }

    private static OwnerAccount account(UUID tenantId, UUID communityId, String phone) {
        OwnerAccount account = new OwnerAccount();
        account.setId(UUID.randomUUID());
        account.setTenantId(tenantId);
        account.setCommunityId(communityId);
        account.setContactId(UUID.randomUUID());
        account.setPhone(phone);
        account.setStatus(OwnerAccount.STATUS_ACTIVE);
        account.setVersion(1L);
        return account;
    }

    private static OwnerAccountBrief brief(OwnerAccount account, String name) {
        return new OwnerAccountBrief(
                account.getId(), account.getContactId(), name, account.getPhone(), account.getStatus());
    }

    private static OwnerUnitQueryService.BoundUnit boundUnit() {
        return new OwnerUnitQueryService.BoundUnit(
                UUID.randomUUID(), UUID.randomUUID(), "A-101", true,
                LocalDate.of(2026, 1, 1), null, 1L);
    }
}
