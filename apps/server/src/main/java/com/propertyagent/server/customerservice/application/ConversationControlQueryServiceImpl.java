package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.ConversationControlQueryService;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * AC-008 接管检查实现（P004-M3-3）。
 *
 * <p>HUMAN_TAKEOVER → false（Agent 写操作拒绝）；AGENT_ACTIVE → true；
 * 对话不存在 → false（保守拒绝，安全侧）。tenantId 由调用方显式传入，
 * null 直接拒绝（防空租户参数绕过租户维度过滤，P004-M3-3 spec 假设 4）。</p>
 */
@Service
public class ConversationControlQueryServiceImpl implements ConversationControlQueryService {

    private final ConversationRepository conversationRepository;

    public ConversationControlQueryServiceImpl(ConversationRepository conversationRepository) {
        this.conversationRepository = conversationRepository;
    }

    @Override
    public boolean isAgentWriteAllowed(UUID tenantId, UUID conversationId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId 不得为空");
        }
        return conversationRepository.findById(tenantId, conversationId)
                .map(c -> !Conversation.CONTROL_HUMAN_TAKEOVER.equals(c.getControlState()))
                .orElse(false);
    }
}
