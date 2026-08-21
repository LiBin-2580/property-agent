package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.customerservice.api.MessageSentEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.HashMap;
import java.util.Map;

/**
 * 消息发送事件监听器（@TransactionalEventListener BEFORE_COMMIT）。
 *
 * <p>监听 MessageSentEvent，同业务事务内登记 Agent Run（Outbox 语义）；
 * 依赖方向单向：agentbridge → customerservice.api，customerservice 不依赖 agentbridge，无环。</p>
 *
 * <p>BEFORE_COMMIT 保证与业务同事务：登记失败 → 事务回滚 → 业务消息不发送。</p>
 */
@Component
public class AgentRunRegistrationListener {

    private static final Logger log = LoggerFactory.getLogger(AgentRunRegistrationListener.class);

    private final AgentRunRegistrationService registrationService;

    public AgentRunRegistrationListener(AgentRunRegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onMessageSent(MessageSentEvent event) {
        // 构造 registrationKey
        String registrationKey = "conversation:" + event.conversationId() + ":message:" + event.messageId();

        // 构造 payload
        Map<String, Object> payload = new HashMap<>();
        payload.put("conversationId", event.conversationId().toString());
        payload.put("messageId", event.messageId().toString());
        payload.put("senderType", event.senderType());
        payload.put("channel", event.channel());
        payload.put("content", event.content());

        // 登记 Agent Run
        AgentRun agentRun = registrationService.registerAgentRun(
                event.tenantId(),
                event.communityId(),
                AgentRun.TYPE_CUSTOMER_SERVICE,
                "agent-run-v1",
                payload,
                registrationKey,
                null  // correlationId 可空
        );

        log.debug("AgentRun registered: agentRunId={}, registrationKey={}",
                agentRun.getAgentRunId(), registrationKey);
    }
}
