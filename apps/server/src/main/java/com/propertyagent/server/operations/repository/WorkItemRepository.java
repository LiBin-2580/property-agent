package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.WorkItem;

import java.util.Optional;
import java.util.UUID;

/**
 * WorkItem Repository 接口（编码约定 §2.2/§2.6）。
 *
 * <p>selectList 纪律：确需单条时用 selectList 取首元素，防止 RLS 上下文缺失 0 行崩溃。</p>
 */
public interface WorkItemRepository {

    void insert(WorkItem workItem);
    int insertIfAbsent(WorkItem workItem);

    Optional<WorkItem> findById(UUID tenantId, UUID id);
    Optional<UUID> findByBusinessKey(UUID tenantId, String businessKey);
}
