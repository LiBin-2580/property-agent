package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.api.AgentControlQueryService;
import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.api.ScopeType;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.customerservice.api.ConversationAutomationEligibility;
import com.propertyagent.server.customerservice.api.ConversationProcessingStateUpdater;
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
 * <p>登记与 processing_state=PROCESSING 置位原子完成（V12 口径"processing_state 由
 * agentbridge 更新"）；对话级暂停（CONVERSATION PAUSED）时不登记也不置 PROCESSING
 * （P006 假设 4、AC-008；M8 链路修复补 M4-3 遗留 TODO）。OWNER/AGENT 级暂停不在此
 * 拦截：即使登记，Agent 执行时 ControlGate 门禁仍会拒绝写工具，属可接受的二级语义。</p>
 *
 * <p>BEFORE_COMMIT 保证与业务同事务：登记失败 → 事务回滚 → 业务消息不发送。</p>
 */
@Component
public class AgentRunRegistrationListener {

    private static final Logger log = LoggerFactory.getLogger(AgentRunRegistrationListener.class);

    private final AgentRunRegistrationService registrationService;
    private final AgentControlQueryService agentControlQueryService;
    private final ConversationProcessingStateUpdater processingStateUpdater;
    private final ConversationAutomationEligibility automationEligibility;

    public AgentRunRegistrationListener(AgentRunRegistrationService registrationService,
                                        AgentControlQueryService agentControlQueryService,
                                        ConversationProcessingStateUpdater processingStateUpdater,
                                        ConversationAutomationEligibility automationEligibility) {
        this.registrationService = registrationService;
        this.agentControlQueryService = agentControlQueryService;
        this.processingStateUpdater = processingStateUpdater;
        this.automationEligibility = automationEligibility;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onMessageSent(MessageSentEvent event) {
        // 系统催缴通知会话：不允许 Agent 自动化（27.d-S1 二级门禁）
        if (!automationEligibility.isAgentAutomationAllowed(event.tenantId(), event.conversationId())) {
            log.info("agent_run_register_skipped_source tenantId={} conversationId={} messageId={}",
                    event.tenantId(), event.conversationId(), event.messageId());
            return;
        }

        // 对话级暂停：不登记、不置 PROCESSING（P006 假设 4、AC-008）
        if (agentControlQueryService.isPaused(ScopeType.CONVERSATION, event.conversationId())) {
            log.info("agent_run_register_skipped_paused tenantId={} conversationId={} messageId={}",
                    event.tenantId(), event.conversationId(), event.messageId());
            return;
        }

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

        // 登记成功即置 processing_state=PROCESSING（与登记同事务原子完成）
        processingStateUpdater.updateProcessingState(
                event.tenantId(), event.conversationId(), "PROCESSING");

        log.debug("AgentRun registered: agentRunId={}, registrationKey={}",
                agentRun.getAgentRunId(), registrationKey);
    }
}
