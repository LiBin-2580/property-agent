package com.propertyagent.server.workorder.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 客服人工转单调用的最小公开应用端口；调用方不得直接访问 workorder Repository。 */
public interface ManualWorkOrderCreationPort {

    /** 在调用方事务中创建人工工单并写入来源事实。 */
    ManualWorkOrderCommands.CreatedWorkOrder createFromConversation(
            ManualWorkOrderCommands.Create command, ManualWorkOrderCommands.ConversationSource source);

    /** 按显式双域和来源消息查来源事实。 */
    Optional<ManualWorkOrderCommands.SourceFact> findBySourceMessage(
            UUID tenantId, UUID communityId, UUID conversationId, UUID sourceMessageId);

    /** 取工单当前客服投影，供已存在来源的新 Key 成功返回。 */
    Optional<ManualWorkOrderCommands.CreatedWorkOrder> findStaffWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId);

    /** 会话详情回源列表，由 workorder 模块查询自身关联表和工单号。 */
    List<ManualWorkOrderCommands.SourceSummary> listConversationSources(
            UUID tenantId, UUID communityId, UUID conversationId);

    /** 管理端工单详情的来源事实。 */
    Optional<ManualWorkOrderCommands.SourceFact> findByWorkOrder(
            UUID tenantId, UUID communityId, UUID workOrderId);
}
