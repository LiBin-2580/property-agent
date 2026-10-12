package com.propertyagent.server.workorder.repository;

import com.propertyagent.server.workorder.domain.ConversationWorkOrderSource;
import com.propertyagent.server.workorder.api.ManualWorkOrderCommands;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** workorder 模块内的来源事实持久化边界。 */
public interface ConversationWorkOrderSourceRepository {

    void activateContext(UUID tenantId, UUID communityId);

    void insert(ConversationWorkOrderSource source);

    Optional<ConversationWorkOrderSource> findBySourceMessage(
            UUID tenantId, UUID communityId, UUID conversationId, UUID sourceMessageId);

    Optional<ConversationWorkOrderSource> findByWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId);

    List<ManualWorkOrderCommands.SourceSummary> listByConversation(
            UUID tenantId, UUID communityId, UUID conversationId);
}
