package com.propertyagent.server.approval.api;

import java.time.Instant;
import java.util.UUID;

/** 审批模块对外能力：工单只负责请求 L2，审批模块负责生命周期。 */
public interface ApprovalRequestService {

    record Created(UUID id, Instant expiresAt) { }

    /** 发起人类型枚举。 */
    enum RequesterType { STAFF, AGENT, SYSTEM }

    Created createWorkOrderAssignment(UUID tenantId, UUID communityId, UUID targetId, long targetVersion,
            String targetSummary, UUID requesterId, String requesterName, String reason,
            String payloadJson, UUID previousRequestId);

    void invalidatePendingWorkOrderApprovals(UUID tenantId, UUID communityId, UUID workOrderId, String reason);

    int expireCurrentTenant(Instant now);

    int expireApproval(UUID tenantId, UUID communityId, UUID approvalRequestId, Instant now);

    /**
     * 创建 COLLECTION_RESUME 审批请求（requires_role003=true）。
     *
     * @param requesterType 发起人类型（STAFF/AGENT/SYSTEM，不允许猜测）
     * @param requesterId   发起人 ID（Agent 传 AgentRun ID，Worker 传 SYSTEM_REQUESTER_ID）
     * @param requesterName 发起人名称
     */
    Created createCollectionResume(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID previousRequestId,
            RequesterType requesterType, UUID requesterId, String requesterName);

    /**
     * 创建 COLLECTION_LETTER_SEND 审批请求（requires_role003=true）。
     *
     * @param requesterType 发起人类型（STAFF/AGENT/SYSTEM，不允许猜测）
     * @param requesterId   发起人 ID（Agent 传 AgentRun ID，Worker 传 SYSTEM_REQUESTER_ID）
     * @param requesterName 发起人名称
     */
    Created createCollectionLetterSend(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID previousRequestId,
            RequesterType requesterType, UUID requesterId, String requesterName);

    /** 查找同一催缴任务版本仍有效的待审批催缴函，不跨模块暴露审批仓库。 */
    java.util.Optional<UUID> findPendingCollectionLetterSend(UUID tenantId, UUID communityId,
            UUID taskId, long targetVersion);

    /** 失效指定目标 ID 的所有待审批催缴函请求。 */
    int invalidatePendingByTargetIds(UUID tenantId, java.util.List<UUID> targetIds, String reason);

    int invalidatePendingCollectionLetterSend(UUID tenantId, UUID communityId, UUID taskId, String reason);

    /**
     * 读取催缴函审批的可信发起人类型（27.d-S1 D30 来源判定）。
     *
     * <p>仅返回 COLLECTION_LETTER_SEND 审批；不存在或非该动作时返回空。</p>
     */
    java.util.Optional<RequesterType> findCollectionLetterRequester(UUID tenantId, UUID communityId,
            UUID approvalRequestId);

    /**
     * 创建 CHARGE_STANDARD_ADJUSTMENT 审批请求（16.d，requires_role003=true）。
     *
     * <p>targetId 为调整申请 ID，targetVersion 为申请时收费标准乐观锁版本；
     * payloadJson 携带 adjustmentId 与申请快照，由 billing 执行器消费。</p>
     */
    Created createChargeStandardAdjustment(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID requesterId,
            String requesterName);
}
