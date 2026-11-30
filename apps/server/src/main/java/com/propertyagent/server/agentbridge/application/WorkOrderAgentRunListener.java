package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.workorder.api.WorkOrderAttachmentsReadyEvent;
import com.propertyagent.server.workorder.api.WorkOrderCreatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 工单进入维修分类就绪时在同一事务登记 Agent Run。
 *
 * <p>无待上传附件时从建单事件登记，有待上传附件时从就绪事件登记。
 * 两个事件共用业务键 work-order:{workOrderId}:created，
 * 保证幂等（重放和并发只产生一个 Run）。</p>
 */
@Component
public class WorkOrderAgentRunListener {

    private static final Logger log = LoggerFactory.getLogger(WorkOrderAgentRunListener.class);

    private final AgentRunRegistrationService registrationService;

    public WorkOrderAgentRunListener(AgentRunRegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onWorkOrderCreated(WorkOrderCreatedEvent event) {
        if (event.attachmentDeadline() == null) {
            register(event.tenantId(), event.communityId(), event.workOrderId());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onAttachmentsReady(WorkOrderAttachmentsReadyEvent event) {
        register(event.tenantId(), event.communityId(), event.workOrderId());
    }

    private void register(UUID tenantId, UUID communityId, UUID workOrderId) {
        String registrationKey = "work-order:" + workOrderId + ":created";
        Map<String, Object> payload = new HashMap<>();
        payload.put("workOrderId", workOrderId.toString());
        payload.put("tenantId", tenantId.toString());
        payload.put("communityId", communityId.toString());

        AgentRun agentRun = registrationService.registerAgentRun(
                tenantId,
                communityId,
                AgentRun.TYPE_WORK_ORDER,
                "agent-run-v1",
                payload,
                registrationKey,
                null
        );

        log.debug("WorkOrderAgentRun registered: agentRunId={}, workOrderId={}, registrationKey={}",
                agentRun.getAgentRunId(), workOrderId, registrationKey);
    }
}
