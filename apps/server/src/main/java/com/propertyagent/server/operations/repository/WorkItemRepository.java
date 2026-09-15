package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.WorkItem;

import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    int completeIfActive(UUID tenantId, UUID id, java.time.Instant updatedAt);

    /**
     * 个人待办列表（角色域过滤）。
     *
     * @param assignedToId  null = 不按分配人过滤（ROLE-001/002/003）
     * @param allowedDomains  允许的业务域集合；null = 全域
     * @param status        状态过滤；null = 不限
     */
    List<WorkItem> listMyWorkItems(UUID tenantId, UUID communityId,
                                   Set<String> allowedDomains, UUID assignedToId,
                                   String status, long offset, int limit);

    long countMyWorkItems(UUID tenantId, UUID communityId,
                          Set<String> allowedDomains, UUID assignedToId,
                          String status);
}
