package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.workorder.api.WorkOrderCreatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.HashMap;
import java.util.Map;

/**
 * 工单创建事件监听器（@TransactionalEventListener BEFORE_COMMIT）。
 *
 * <p>监听 WorkOrderCreatedEvent，同业务事务内登记 WORK_ORDER 类型 Agent Run；
 * registrationKey 使用稳定业务键 work-order:{workOrderId}:created，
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
        String registrationKey = "work-order:" + event.workOrderId() + ":created";

        Map<String, Object> payload = new HashMap<>();
        payload.put("workOrderId", event.workOrderId().toString());
        payload.put("tenantId", event.tenantId().toString());
        payload.put("communityId", event.communityId().toString());

        AgentRun agentRun = registrationService.registerAgentRun(
                event.tenantId(),
                event.communityId(),
                AgentRun.TYPE_WORK_ORDER,
                "agent-run-v1",
                payload,
                registrationKey,
                null
        );

        log.debug("WorkOrderAgentRun registered: agentRunId={}, workOrderId={}, registrationKey={}",
                agentRun.getAgentRunId(), event.workOrderId(), registrationKey);
    }
}
