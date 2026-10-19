package com.propertyagent.server.collection.application;

import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/** collection 内的批次 Worker；租约重领只接续仍为 PENDING 的项。 */
@Component
public class CollectionReminderBatchTaskHandler implements TaskHandler {
    private final CollectionReminderBatchService batches;
    private final ObjectMapper mapper;

    public CollectionReminderBatchTaskHandler(CollectionReminderBatchService batches, ObjectMapper mapper) {
        this.batches = batches;
        this.mapper = mapper;
    }

    @Override public String type() { return CollectionReminderBatchService.TASK_TYPE; }

    @Override
    public void handle(String payloadJson) {
        TenantContext context = requireContext();
        try {
            batches.process(context.tenantId(), context.communityId(), batchId(payloadJson));
        } catch (RuntimeException failure) {
            throw new IllegalStateException("COLLECTION_REMINDER_BATCH_PROCESSING_FAILED", failure);
        }
    }

    @Override
    public boolean completedAfterExhaustion(String payloadJson) {
        TenantContext context = requireContext();
        return batches.completed(context.tenantId(), context.communityId(), batchId(payloadJson));
    }

    @Override
    public void onFinalFailure(String payloadJson) {
        TenantContext context = requireContext();
        batches.interrupt(context.tenantId(), context.communityId(), batchId(payloadJson));
    }

    private UUID batchId(String payloadJson) {
        try {
            var node = mapper.readTree(payloadJson);
            if (!"v1".equals(node.path("schemaVersion").asText())) throw new IllegalArgumentException();
            return UUID.fromString(node.path("batchId").asText());
        } catch (Exception failure) {
            throw new IllegalStateException("COLLECTION_REMINDER_BATCH_PAYLOAD_INVALID");
        }
    }

    private TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null) throw new IllegalStateException("COLLECTION_REMINDER_BATCH_CONTEXT_MISSING");
        return context;
    }
}
