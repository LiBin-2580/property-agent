package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.customerservice.domain.Message;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 消息仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律 selectList（P003 §12 发现 1）；最后一条消息经
 * MessageMapper.selectLastByConversationIds（DISTINCT ON，PG 18.x 特性）。</p>
 */
@Repository
public class MessageRepositoryImpl implements MessageRepository {

    private final MessageMapper messageMapper;

    public MessageRepositoryImpl(MessageMapper messageMapper) {
        this.messageMapper = messageMapper;
    }

    @Override
    public void insert(Message message) {
        messageMapper.insert(message);
    }

    @Override
    public Optional<Message> findByIdInConversation(UUID tenantId, UUID communityId,
                                                    UUID conversationId, UUID messageId) {
        return messageMapper.selectList(new LambdaQueryWrapper<Message>()
                        .eq(Message::getTenantId, tenantId)
                        .eq(Message::getCommunityId, communityId)
                        .eq(Message::getConversationId, conversationId)
                        .eq(Message::getId, messageId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<Message> listByConversation(UUID tenantId, UUID conversationId) {
        return messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getTenantId, tenantId)
                .eq(Message::getConversationId, conversationId)
                .orderByAsc(Message::getCreatedAt));
    }

    @Override
    public List<Message> listRecentByConversation(UUID tenantId, UUID conversationId,
                                                  UUID excludedMessageId, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 10));
        List<Message> recent = new ArrayList<>(messageMapper.selectRecentByConversation(
                tenantId, conversationId, excludedMessageId, boundedLimit));
        Collections.reverse(recent);
        return recent;
    }

    @Override
    public Map<UUID, Message> findLastByConversationIds(UUID tenantId, List<UUID> conversationIds) {
        if (conversationIds == null || conversationIds.isEmpty()) {
            return Map.of();
        }
        return messageMapper.selectLastByConversationIds(tenantId, conversationIds).stream()
                .collect(Collectors.toMap(Message::getConversationId, m -> m, (a, b) -> a));
    }
}
