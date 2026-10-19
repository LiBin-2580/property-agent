package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.ConversationAutomationEligibility;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** 对话 Agent 自动化资格实现（27.d-S1）：系统催缴通知会话不参与自动化。 */
@Component
public class ConversationAutomationEligibilityImpl implements ConversationAutomationEligibility {

    private final ConversationRepository conversationRepository;

    public ConversationAutomationEligibilityImpl(ConversationRepository conversationRepository) {
        this.conversationRepository = conversationRepository;
    }

    @Override
    public boolean isAgentAutomationAllowed(UUID tenantId, UUID conversationId) {
        if (tenantId == null || conversationId == null) {
            return false;
        }
        return conversationRepository.findById(tenantId, conversationId)
                .map(conversation -> !Conversation.SOURCE_COLLECTION_REMINDER.equals(conversation.getSource()))
                .orElse(false);
    }
}
