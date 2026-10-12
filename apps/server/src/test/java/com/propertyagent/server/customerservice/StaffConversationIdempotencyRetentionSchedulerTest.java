package com.propertyagent.server.customerservice;

import com.propertyagent.server.customerservice.application.StaffConversationIdempotencyRetentionScheduler;
import com.propertyagent.server.customerservice.application.StaffConversationIdempotencyRetentionService;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StaffConversationIdempotencyRetentionSchedulerTest {

    @Test
    void workOrderCleanupStillRunsWhenStaffCleanupFails() {
        StaffConversationIdempotencyRetentionService service = mock(StaffConversationIdempotencyRetentionService.class);
        UUID tenantId = UUID.randomUUID();
        UUID communityId = UUID.randomUUID();
        when(service.cleanup(tenantId, communityId)).thenThrow(new IllegalStateException("test failure"));
        when(service.cleanupConversationWorkOrder(tenantId, communityId))
                .thenReturn(new StaffConversationIdempotencyRetentionService.CleanupResult(
                        Instant.now(), 0, 0, Duration.ZERO, false));

        StaffConversationIdempotencyRetentionScheduler scheduler =
                new StaffConversationIdempotencyRetentionScheduler(service, tenantId.toString(), communityId.toString());
        scheduler.runPeriodically();

        verify(service, times(1)).cleanup(tenantId, communityId);
        verify(service, times(1)).cleanupConversationWorkOrder(tenantId, communityId);
    }
}
