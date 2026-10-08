package com.propertyagent.server.workflow.application;

import com.propertyagent.server.operations.api.OwnerNotificationExecutionPort;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import java.util.UUID;

/** 租约重领时只处理 PENDING 项；错误消息始终是安全分类码。 */
@Component
public class OwnerNotificationTaskHandler implements TaskHandler {
    public static final String TYPE = "owner_notification_batch";
    private final OwnerNotificationExecutionPort execution;
    private final ObjectMapper mapper;

    public OwnerNotificationTaskHandler(OwnerNotificationExecutionPort execution, ObjectMapper mapper) {
        this.execution = execution;
        this.mapper = mapper;
    }

    @Override public String type() { return TYPE; }

    @Override public void handle(String payloadJson) {
        try {
            TenantContext context = requireContext();
            execution.process(context.tenantId(), context.communityId(), batchId(payloadJson));
        } catch (Exception exception) {
            throw new IllegalStateException("OWNER_NOTIFICATION_PROCESSING_FAILED");
        }
    }

    @Override public boolean completedAfterExhaustion(String payloadJson) {
        TenantContext context = requireContext();
        return execution.completed(context.tenantId(), context.communityId(), batchId(payloadJson));
    }

    @Override public void onFinalFailure(String payloadJson) {
        TenantContext context = requireContext();
        execution.interrupt(context.tenantId(), context.communityId(), batchId(payloadJson));
    }

    private UUID batchId(String payloadJson) {
        try {
            var node = mapper.readTree(payloadJson);
            if (!"v1".equals(node.path("schemaVersion").asText()))
                throw new IllegalArgumentException("版本无效");
            return UUID.fromString(node.path("batchId").asText());
        } catch (Exception exception) {
            throw new IllegalStateException("OWNER_NOTIFICATION_PAYLOAD_INVALID");
        }
    }

    private TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null) throw new IllegalStateException("OWNER_NOTIFICATION_CONTEXT_MISSING");
        return context;
    }
}
