package com.propertyagent.server.identity;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerUnitQueryService;
import com.propertyagent.server.identity.application.InternalAccountPrincipal;
import com.propertyagent.server.identity.application.OwnerAccountApplicationService;
import com.propertyagent.server.identity.domain.OwnerAccount;
import com.propertyagent.server.identity.dto.OwnerAccountUpdateRequest;
import com.propertyagent.server.identity.repository.OwnerAccountRepository;
import com.propertyagent.server.identity.session.InternalSessionManager;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.LocalDate;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
                mock(AuditEventService.class),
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

    @Test
    void staleVersionConflictDoesNotRevokeSessionsOrAppendAudit() {
        UUID tenantId = UUID.randomUUID();
        UUID communityId = UUID.randomUUID();
        UUID operatorId = UUID.randomUUID();
        OwnerAccount account = account(tenantId, communityId, "13800000001");
        OwnerAccountRepository repository = mock(OwnerAccountRepository.class);
        InternalSessionManager sessionManager = mock(InternalSessionManager.class);
        AuditEventService audit = mock(AuditEventService.class);
        when(repository.findById(tenantId, account.getId())).thenReturn(Optional.of(account));
        when(repository.findByPhone(tenantId, "13800000009")).thenReturn(Optional.empty());
        when(repository.update(account)).thenReturn(0);
        OwnerAccountApplicationService service = new OwnerAccountApplicationService(
                repository, mock(PasswordEncoder.class), sessionManager, mock(JdbcTemplate.class),
                mock(OwnerUnitQueryService.class), audit, Clock.systemUTC(), tenantId, communityId);
        var operator = new InternalAccountPrincipal(operatorId, "unit-operator", "单元操作员",
                tenantId, communityId, "测试小区", List.of("ROLE-001"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                operator, null, List.of(new SimpleGrantedAuthority("ROLE-001"))));

        try {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> service.updateOwnerAccount(account.getId(), new OwnerAccountUpdateRequest("13800000009")));
            assertEquals("VERSION_CONFLICT", error.getCode());
        } finally {
            SecurityContextHolder.clearContext();
        }

        verify(sessionManager, never()).revokeAllAtomically(any());
        verify(audit, never()).append(any());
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
