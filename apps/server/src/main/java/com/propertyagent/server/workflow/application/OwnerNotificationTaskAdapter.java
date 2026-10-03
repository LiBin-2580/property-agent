package com.propertyagent.server.workflow.application;

import com.propertyagent.server.operations.api.OwnerNotificationTaskPort;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import org.springframework.stereotype.Component;
import java.util.UUID;

/** 公告任务载荷只含批次 ID，正文和名单留在受 RLS 保护的业务表。 */
@Component
public class OwnerNotificationTaskAdapter implements OwnerNotificationTaskPort {
    private final TaskEnqueueService queue;
    public OwnerNotificationTaskAdapter(TaskEnqueueService queue) { this.queue = queue; }

    @Override
    public void enqueue(UUID batchId) {
        queue.enqueueWithAttempts(OwnerNotificationTaskHandler.TYPE,
                "{\"schemaVersion\":\"v1\",\"batchId\":\"" + batchId + "\"}",
                batchId.toString(), 3);
    }
}
