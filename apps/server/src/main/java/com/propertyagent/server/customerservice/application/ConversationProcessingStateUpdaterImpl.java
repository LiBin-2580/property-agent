package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.ConversationProcessingStateUpdater;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * 对话处理状态更新实现（假设 9：条件更新，不经乐观锁）。
 *
 * <p>UPDATE conversation SET processing_state=?, updated_at=? WHERE id=? AND tenant_id=?；
 * M4-1b 阶段仅终态回写，非终态不调用。</p>
 */
@Service
public class ConversationProcessingStateUpdaterImpl implements ConversationProcessingStateUpdater {

    private static final Logger log = LoggerFactory.getLogger(ConversationProcessingStateUpdaterImpl.class);

    private final ConversationRepository conversationRepository;

    public ConversationProcessingStateUpdaterImpl(ConversationRepository conversationRepository) {
        this.conversationRepository = conversationRepository;
    }

    @Override
    @Transactional
    public void updateProcessingState(UUID tenantId, UUID conversationId, String processingState) {
        int rows = conversationRepository.updateProcessingState(tenantId, conversationId, processingState, Instant.now());
        if (rows > 0) {
            log.debug("processing_state_updated tenantId={} conversationId={} processingState={}",
                    tenantId, conversationId, processingState);
        } else {
            log.warn("processing_state_update_failed tenantId={} conversationId={} processingState={} reason=not_found",
                    tenantId, conversationId, processingState);
        }
    }

    @Override
    @Transactional
    public void markWaitingStaff(UUID tenantId, UUID conversationId) {
        int rows = conversationRepository.markWaitingStaff(tenantId, conversationId, Instant.now());
        if (rows != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "对话状态已变化，无法标记为等待客服");
        }
        log.debug("conversation_waiting_staff tenantId={} conversationId={}", tenantId, conversationId);
    }
}
