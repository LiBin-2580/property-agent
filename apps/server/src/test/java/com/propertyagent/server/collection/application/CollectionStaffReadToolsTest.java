package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CollectionStaffReadToolsTest {
    private final CollectionTaskService tasks = mock(CollectionTaskService.class);
    private final CollectionTaskRepository repository = mock(CollectionTaskRepository.class);
    private final CollectionStaffReadTools source = new CollectionStaffReadTools(tasks,
            mock(PaymentPromiseApplicationService.class), mock(ServiceDisputeApplicationService.class), repository);
    private final UUID tenantId = UUID.randomUUID();
    private final UUID communityId = UUID.randomUUID();
    private final UUID billId = UUID.randomUUID();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void customerServiceCannotLookUpFinanceData() {
        authenticate("ROLE-002");

        assertThatThrownBy(() -> source.execute("collection_tasks_for_bill", Map.of("billId", billId.toString()), 1))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(repository, tasks);
    }

    @Test
    void linkedTasksUseTrustedScopeAndNeverReturnOwnerDetails() {
        authenticate("ROLE-003");
        var allowed = task(communityId);
        var otherCommunity = task(UUID.randomUUID());
        when(repository.findByBillId(tenantId, billId)).thenReturn(List.of(otherCommunity, allowed));

        var section = source.execute("collection_tasks_for_bill", Map.of("billId", billId.toString()), 1).get(0);

        verify(repository).findByBillId(tenantId, billId);
        assertThat(section.total()).isEqualTo(1L);
        assertThat(section.rows()).singleElement().satisfies(row -> {
            assertThat(row.recordId()).isEqualTo(allowed.getId().toString());
            assertThat(row.values()).containsOnlyKeys("status", "stage", "created");
        });
    }

    private void authenticate(String role) {
        var authentication = new UsernamePasswordAuthenticationToken("staff", null,
                List.of(new SimpleGrantedAuthority(role)));
        authentication.setDetails(new TenantContext(tenantId, communityId, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private CollectionTask task(UUID community) {
        var task = new CollectionTask();
        task.setId(UUID.randomUUID());
        task.setTenantId(tenantId);
        task.setCommunityId(community);
        task.setBillId(billId);
        task.setOwnerAccountId(UUID.randomUUID());
        task.setStatus(CollectionTask.STATUS_PAUSED);
        task.setPausedReason("Internal notes");
        task.setCurrentStage(7);
        task.setCreatedAt(Instant.parse("2026-11-15T00:00:00Z"));
        return task;
    }
}
