package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.CollectionReminder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;

/**
 * 催缴提醒仓库（collection 模块内部数据访问契约）。
 */
public interface CollectionReminderRepository {

    record ReminderQueryResult(long total, long sentCount, long failedCount, long retryCount,
                               List<CollectionReminder> items) { }

    Optional<CollectionReminder> findById(UUID tenantId, UUID id);

    List<CollectionReminder> findByTaskId(UUID tenantId, UUID taskId);

    ReminderQueryResult queryByTask(UUID tenantId, UUID communityId, UUID taskId, String status,
                                    Instant createdFrom, Instant createdUntil, long offset, int limit);

    Optional<CollectionReminder> findByTaskIdAndStage(UUID tenantId, UUID taskId, int stage);

    void insert(CollectionReminder reminder);

    int update(CollectionReminder reminder);

    /** 按 businessKey 查找（防重复发送）。 */
    Optional<CollectionReminder> findByBusinessKey(UUID tenantId, String businessKey);

    /** 按催缴函审批 ID 查批量项来源（27.d-S1 D30 可信来源判定）。 */
    Optional<BatchApprovalOrigin> findBatchItemByApprovalId(UUID tenantId, UUID communityId, UUID approvalId);

    record BatchApprovalOrigin(UUID batchId, UUID itemId) { }

    /**
     * 原子 claim：PENDING/RETRY → SENDING。
     * 返回 1 表示 claim 成功，0 表示已被其他进程 claim。
     */
    int claimForSending(UUID tenantId, UUID reminderId);

    /**
     * 完成发送：SENDING → SENT/FAILED。
     * 返回 1 表示更新成功。
     */
    int completeSending(UUID tenantId, UUID reminderId, String targetStatus,
                        java.time.Instant sentAt, String skipReason);

    Optional<CollectionReminder> findByIdForUpdate(UUID tenantId, UUID communityId, UUID taskId, UUID id);

    int skipPendingOrDraft(UUID tenantId, UUID communityId, UUID taskId, UUID id, String reason);

    int transitionStatus(UUID tenantId, UUID id, String fromStatus, String toStatus, String content);

    int refreshRetryableContent(UUID tenantId, UUID communityId, UUID taskId, UUID reminderId,
                                String expectedStatus, String templateId, String content, String channel);
}
