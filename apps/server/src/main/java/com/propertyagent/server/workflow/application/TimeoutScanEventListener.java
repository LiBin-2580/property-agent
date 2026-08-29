package com.propertyagent.server.workflow.application;

import com.propertyagent.server.workorder.api.WorkOrderCreatedEvent;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 工单创建后自动入队超时扫描任务。
 *
 * <p>通过监听 WorkOrderCreatedEvent 打破 workflow→workorder 的循环依赖：
 * workorder 不再直接依赖 workflow.api.TaskEnqueueService，
 * 而是通过事件驱动由 workflow 模块自行入队扫描任务。</p>
 */
@Component
public class TimeoutScanEventListener {

    private final TaskEnqueueService tasks;

    public TimeoutScanEventListener(TaskEnqueueService tasks) {
        this.tasks = tasks;
    }

    @EventListener
    public void onWorkOrderCreated(WorkOrderCreatedEvent event) {
        Instant now = Instant.now();
        String key = "workorder-timeout:" + event.tenantId() + ":" + event.communityId()
                + ":" + now.getEpochSecond() / 60;
        tasks.enqueueAt("workorder_timeout_scan", "{}", key, now);
    }
}
