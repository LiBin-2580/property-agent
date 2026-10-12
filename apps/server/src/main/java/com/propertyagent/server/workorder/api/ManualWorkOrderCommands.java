package com.propertyagent.server.workorder.api;

import java.time.Instant;
import java.util.UUID;

/** workorder.api 的人工建单与会话来源类型，避免跨模块暴露 DTO、实体或 Repository。 */
public final class ManualWorkOrderCommands {
    private ManualWorkOrderCommands() { }

    public record Create(UUID unitId, String category, String description, String contactPhone) { }

    public record ConversationSource(UUID conversationId, UUID sourceMessageId,
                                     String senderType, int fingerprintVersion,
                                     String initialRequestHash) { }

    public record SourceFact(UUID conversationId, UUID sourceMessageId, String senderType,
                             UUID workOrderId, int fingerprintVersion,
                             String initialRequestHash, Instant createdAt) { }

    public record SourceSummary(UUID workOrderId, String workOrderNo, UUID sourceMessageId,
                                Instant createdAt) { }

    public record CreatedWorkOrder(UUID id, String no, UUID unitId, String unitName, String ownerName,
                                   String category, String description, String status, String riskLevel,
                                   UUID assignedRepairerId, String assignedRepairerName,
                                   Instant expectedCompletionAt, boolean cancelRequested,
                                   Instant createdAt, Instant updatedAt, String version) { }
}
