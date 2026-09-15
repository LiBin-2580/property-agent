package com.propertyagent.server.operations;

import com.propertyagent.server.operations.application.WorkItemServiceImpl;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WorkItemServiceTest {
    private final WorkItemRepository repository = mock(WorkItemRepository.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final AuditEventService auditEventService = mock(AuditEventService.class);
    private final WorkItemServiceImpl service = new WorkItemServiceImpl(
            repository, eventPublisher, auditEventService);
    private final UUID tenant = UUID.randomUUID(), community = UUID.randomUUID(), object = UUID.randomUUID();

    @Test
    void sameBusinessKeyReturnsExistingIdWithoutSecondInsert() {
        UUID existing = UUID.randomUUID();
        when(repository.insertIfAbsent(any())).thenReturn(0);
        when(repository.findByBusinessKey(tenant, "wo:1")).thenReturn(Optional.of(existing));
        assertEquals(existing, service.createWorkItemIfAbsent(tenant, community, "L3_CASE", object, "risk", null, "wo:1", "WORK_ORDER"));
        verify(repository).findByBusinessKey(tenant, "wo:1");
    }

    @Test
    void newBusinessKeyReturnsInsertedId() {
        when(repository.insertIfAbsent(any())).thenReturn(1);
        UUID id = service.createWorkItemIfAbsent(tenant, community, "WORK_ORDER_TIMEOUT", object, "timeout", null, "wo:timeout:1");
        verify(repository, never()).findByBusinessKey(any(), any());
        verify(repository).insertIfAbsent(any());
        assertEquals(36, id.toString().length());
    }

    @Test
    void differentBusinessKeysCreateSeparateRows() {
        when(repository.insertIfAbsent(any())).thenReturn(1);
        UUID first = service.createWorkItemIfAbsent(tenant, community, "L3_CASE", object, "first", null, "wo:1", "WORK_ORDER");
        UUID second = service.createWorkItemIfAbsent(tenant, community, "L3_CASE", object, "second", null, "wo:2", "WORK_ORDER");
        verify(repository, times(2)).insertIfAbsent(any());
        org.junit.jupiter.api.Assertions.assertNotEquals(first, second);
    }
}
