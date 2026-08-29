package com.propertyagent.server.collection.repository;

import com.propertyagent.server.collection.domain.CollectionReminder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 催缴提醒仓库（collection 模块内部数据访问契约）。
 */
public interface CollectionReminderRepository {

    List<CollectionReminder> findByTaskId(UUID tenantId, UUID taskId);

    Optional<CollectionReminder> findByTaskIdAndStage(UUID tenantId, UUID taskId, int stage);

    void insert(CollectionReminder reminder);

    int update(CollectionReminder reminder);

    /** 按 businessKey 查找（防重复发送）。 */
    Optional<CollectionReminder> findByBusinessKey(UUID tenantId, String businessKey);
}
