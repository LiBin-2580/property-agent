package com.propertyagent.server.approval.api;

import java.time.Instant;
import java.util.UUID;

/** 审批模块对外能力：工单只负责请求 L2，审批模块负责生命周期。 */
public interface ApprovalRequestService {
    record Created(UUID id, Instant expiresAt) { }
    Created createWorkOrderAssignment(UUID tenantId, UUID communityId, UUID targetId, long targetVersion,
            String targetSummary, UUID requesterId, String requesterName, String reason,
            String payloadJson, UUID previousRequestId);
    void invalidatePendingWorkOrderApprovals(UUID tenantId, UUID communityId, UUID workOrderId, String reason);
    int expireCurrentTenant(Instant now);
    int expireApproval(UUID tenantId, UUID communityId, UUID approvalRequestId, Instant now);
    /** 创建 COLLECTION_RESUME 审批请求（requires_role003=true）。 */
    Created createCollectionResume(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID previousRequestId);
    /** 创建 COLLECTION_LETTER_SEND 审批请求（requires_role003=true）。 */
    Created createCollectionLetterSend(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID previousRequestId);
}
