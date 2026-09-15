package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServiceDisputeApplicationServiceTest {

    @Test
    void closeDoesNotResumeTasksWhenOptimisticUpdateFails() {
        ServiceDisputeRepository disputes = mock(ServiceDisputeRepository.class);
        CollectionTaskRepository tasks = mock(CollectionTaskRepository.class);
        UUID tenantId = UUID.randomUUID();
        UUID unitId = UUID.randomUUID();
        UUID disputeId = UUID.randomUUID();

        ServiceDispute dispute = new ServiceDispute();
        dispute.setId(disputeId);
        dispute.setTenantId(tenantId);
        dispute.setUnitId(unitId);
        dispute.setStatus(ServiceDispute.STATUS_RECOVERY_PENDING);
        dispute.setVersion(7L);
        when(disputes.findById(tenantId, disputeId)).thenReturn(Optional.of(dispute));
        when(disputes.closeRecoveryPending(
                eq(tenantId), eq(disputeId), eq(7L), anyString(),
                any(java.time.Instant.class))).thenReturn(0);

        ServiceDisputeApplicationService service = new ServiceDisputeApplicationService(
                disputes, tasks,
                mock(ConversationUnitQueryService.class), mock(ApprovalRequestService.class),
                mock(WorkOrderQueryService.class), mock(CollectionUnitLockService.class));

        assertThrows(BusinessException.class,
                () -> service.closeDisputeAndResume(tenantId, disputeId, 7L, UUID.randomUUID()));
        verify(tasks, never()).resumeDisputePausedByUnitId(tenantId, unitId);
    }
}
