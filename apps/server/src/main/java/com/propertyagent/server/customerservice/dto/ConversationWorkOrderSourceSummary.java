package com.propertyagent.server.customerservice.dto;

import java.util.UUID;

/** 客服会话详情中的最小工单来源列表项。 */
public record ConversationWorkOrderSourceSummary(UUID workOrderId, String no, UUID sourceMessageId) { }
