package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.ConversationContextQueryService;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.customerservice.repository.MessageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 对话上下文只读查询服务实现。
 *
 * <p>查询 conversation 表（id/status/controlState）+ 业主基本信息（脱敏）。
 * 事务边界：只读查询，@Transactional(readOnly = true)；跨模块查询采用最终一致性。</p>
 */
@Service
@Transactional(readOnly = true)
public class ConversationContextQueryServiceImpl implements ConversationContextQueryService {

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;

    public ConversationContextQueryServiceImpl(ConversationRepository conversationRepository,
                                               MessageRepository messageRepository) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
    }

    @Override
    public ConversationContext getContext(UUID tenantId, UUID conversationId) {
        return getContext(tenantId, conversationId, null);
    }

    @Override
    public ConversationContext getContext(UUID tenantId, UUID conversationId, UUID currentMessageId) {
        // selectList 纪律
        List<Conversation> conversations = conversationRepository.findByConversationId(tenantId, conversationId);
        if (conversations.isEmpty()) {
            return null;
        }

        Conversation conversation = conversations.get(0);

        return new ConversationContext(
                conversation.getId(),
                conversation.getStatus(),
                conversation.getControlState(),
                conversation.getOwnerAccountId(),
                null, // ownerName 需要跨模块查询 identity.api（M4 阶段暂不实现）
                conversation.getUnitId(),
                messageRepository.listRecentByConversation(
                                tenantId, conversationId, currentMessageId, 10).stream()
                        .map(message -> new ConversationMessageContext(
                                message.getId(), message.getSenderType(),
                                message.getContent(), message.getCreatedAt()))
                        .toList()
        );
    }

    @Override
    public Optional<UUID> findLatestConversationIdByOwner(UUID tenantId, UUID ownerAccountId) {
        List<Conversation> conversations = conversationRepository.pageByOwner(
                tenantId, ownerAccountId, 0, 1);
        return conversations.stream().map(Conversation::getId).findFirst();
    }

    @Override
    public Optional<UUID> findLatestConversationId(UUID tenantId, UUID communityId,
            UUID ownerAccountId, UUID unitId) {
        return conversationRepository.findLatestIdByCommunityOwnerAndUnit(
                tenantId, communityId, ownerAccountId, unitId);
    }

    @Override
    public Map<UUID, String> findControlTargetNames(UUID tenantId, Collection<UUID> conversationIds) {
        if (conversationIds == null || conversationIds.isEmpty()) {
            return Collections.emptyMap();
        }
        // 批量查询对话，组装 scopeName
        List<Conversation> conversations = conversationRepository.findByIds(tenantId, conversationIds);
        return conversations.stream()
                .collect(Collectors.toMap(
                        Conversation::getId,
                        c -> c.getOwnerAccountId() != null
                                ? c.getOwnerAccountId().toString().substring(0, 8) + "…的对话"
                                : "对话 " + c.getId().toString().substring(0, 8)));
    }
}
