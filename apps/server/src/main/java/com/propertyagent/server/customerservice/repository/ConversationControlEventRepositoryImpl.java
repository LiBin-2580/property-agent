package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.customerservice.domain.ConversationControlEvent;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 控制事件仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律 selectList（P003 §12 发现 1：selectOne 不触发
 * TenantSqlInterceptor）；只追加语义由上层保证（无更新/删除端点）。</p>
 */
@Repository
public class ConversationControlEventRepositoryImpl implements ConversationControlEventRepository {

    private final ConversationControlEventMapper conversationControlEventMapper;

    public ConversationControlEventRepositoryImpl(
            ConversationControlEventMapper conversationControlEventMapper) {
        this.conversationControlEventMapper = conversationControlEventMapper;
    }

    @Override
    public void insert(ConversationControlEvent event) {
        conversationControlEventMapper.insert(event);
    }

    @Override
    public Optional<ConversationControlEvent> findLatestByConversationId(UUID tenantId,
                                                                          UUID conversationId) {
        List<ConversationControlEvent> events = conversationControlEventMapper
                .selectList(new LambdaQueryWrapper<ConversationControlEvent>()
                        .eq(ConversationControlEvent::getTenantId, tenantId)
                        .eq(ConversationControlEvent::getConversationId, conversationId)
                        .orderByDesc(ConversationControlEvent::getOccurredAt)
                        .last("LIMIT 1"));
        return events.stream().findFirst();
    }
}
