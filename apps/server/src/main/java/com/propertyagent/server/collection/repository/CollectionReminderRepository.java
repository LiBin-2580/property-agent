package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.CollectionReminder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 催缴提醒仓库（collection 模块内部数据访问契约）。
 */
public interface CollectionReminderRepository {

    Optional<CollectionReminder> findById(UUID tenantId, UUID id);

    List<CollectionReminder> findByTaskId(UUID tenantId, UUID taskId);

    Optional<CollectionReminder> findByTaskIdAndStage(UUID tenantId, UUID taskId, int stage);

    void insert(CollectionReminder reminder);

    int update(CollectionReminder reminder);

    /** 按 businessKey 查找（防重复发送）。 */
    Optional<CollectionReminder> findByBusinessKey(UUID tenantId, String businessKey);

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
}
