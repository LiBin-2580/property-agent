package com.propertyagent.server.workorder.domain;

import java.time.Instant;
import java.util.UUID;

/** 不可变的客服会话消息与工单来源事实。 */
public record ConversationWorkOrderSource(UUID id, UUID tenantId, UUID communityId,
                                          UUID conversationId, UUID sourceMessageId,
                                          String senderType, UUID workOrderId,
                                          int fingerprintVersion, String initialRequestHash, UUID createdBy,
                                          Instant createdAt) { }
