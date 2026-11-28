package com.propertyagent.server.workflow.application;

import com.propertyagent.server.workflow.api.TaskEnqueueService;
import com.propertyagent.server.workflow.api.TaskHandler;
import com.propertyagent.server.workorder.api.WorkOrderAttachmentTimeout;
import com.propertyagent.server.workorder.api.WorkOrderCreatedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/** Durable text fallback when an owner upload sequence is abandoned. */
@Component
public class WorkOrderAttachmentTimeoutTaskHandler implements TaskHandler {
    private final TaskEnqueueService tasks;
    private final WorkOrderAttachmentTimeout attachments;
    private final ObjectMapper mapper;

    public WorkOrderAttachmentTimeoutTaskHandler(TaskEnqueueService tasks,
            WorkOrderAttachmentTimeout attachments, ObjectMapper mapper) {
        this.tasks = tasks;
        this.attachments = attachments;
        this.mapper = mapper;
    }

    @EventListener
    public void onWorkOrderCreated(WorkOrderCreatedEvent event) {
        if (event.attachmentDeadline() != null) {
            tasks.enqueueAt(type(), mapper.writeValueAsString(new Timeout(event.workOrderId())),
                    "work-order:" + event.workOrderId() + ":attachment-timeout", event.attachmentDeadline());
        }
    }

    @Override
    public String type() {
        return "workorder_attachment_timeout";
    }

    @Override
    public void handle(String payloadJson) {
        attachments.expire(mapper.readValue(payloadJson, Timeout.class).workOrderId());
    }

    private record Timeout(UUID workOrderId) { }
}
