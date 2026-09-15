package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.domain.WorkItem;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * WorkItem Repository 实现（编码约定 §2.6，selectList 纪律）。
 */
@Repository
public class WorkItemRepositoryImpl implements WorkItemRepository {

    private final WorkItemMapper workItemMapper;

    public WorkItemRepositoryImpl(WorkItemMapper workItemMapper) {
        this.workItemMapper = workItemMapper;
    }

    @Override
    public void insert(WorkItem workItem) {
        workItemMapper.insert(workItem);
    }

    @Override
    public int insertIfAbsent(WorkItem workItem) {
        return workItemMapper.insertIfAbsent(workItem.getId(), workItem.getTenantId(), workItem.getCommunityId(), workItem.getType(), workItem.getStatus(), workItem.getObjectId(), workItem.getSummary(), workItem.getAssignedToId(), workItem.getBusinessKey(), workItem.getBusinessDomain(), workItem.getCreatedAt(), workItem.getUpdatedAt());
    }

    @Override
    public Optional<WorkItem> findById(UUID tenantId, UUID id) {
        LambdaQueryWrapper<WorkItem> wrapper = new LambdaQueryWrapper<WorkItem>()
                .eq(WorkItem::getTenantId, tenantId)
                .eq(WorkItem::getId, id);
        return workItemMapper.selectList(wrapper).stream().findFirst();
    }

    @Override
    public Optional<UUID> findByBusinessKey(UUID tenantId, String businessKey) {
        LambdaQueryWrapper<WorkItem> wrapper = new LambdaQueryWrapper<WorkItem>().eq(WorkItem::getTenantId, tenantId).eq(WorkItem::getBusinessKey, businessKey);
        return workItemMapper.selectList(wrapper).stream().map(WorkItem::getId).findFirst();
    }

    @Override
    public int completeIfActive(UUID tenantId, UUID id, java.time.Instant updatedAt) {
        return workItemMapper.completeIfActive(tenantId, id, updatedAt);
    }

    @Override
    public List<WorkItem> listMyWorkItems(UUID tenantId, UUID communityId,
                                           Set<String> allowedDomains, UUID assignedToId,
                                           String status, long offset, int limit) {
        LambdaQueryWrapper<WorkItem> wrapper = buildMyWorkItemsFilter(
                tenantId, communityId, allowedDomains, assignedToId, status);
        wrapper.orderByAsc(WorkItem::getDueAt)
                .orderByDesc(WorkItem::getCreatedAt)
                .orderByDesc(WorkItem::getId)
                .last("LIMIT " + limit + " OFFSET " + offset);
        return workItemMapper.selectList(wrapper);
    }

    @Override
    public long countMyWorkItems(UUID tenantId, UUID communityId,
                                  Set<String> allowedDomains, UUID assignedToId,
                                  String status) {
        LambdaQueryWrapper<WorkItem> wrapper = buildMyWorkItemsFilter(
                tenantId, communityId, allowedDomains, assignedToId, status);
        return workItemMapper.selectCount(wrapper);
    }

    private LambdaQueryWrapper<WorkItem> buildMyWorkItemsFilter(
            UUID tenantId, UUID communityId,
            Set<String> allowedDomains, UUID assignedToId,
            String status) {
        LambdaQueryWrapper<WorkItem> wrapper = new LambdaQueryWrapper<WorkItem>()
                .eq(WorkItem::getTenantId, tenantId)
                .eq(WorkItem::getCommunityId, communityId);
        if (allowedDomains != null && !allowedDomains.isEmpty()) {
            wrapper.in(WorkItem::getBusinessDomain, allowedDomains);
        }
        if (assignedToId != null) {
            wrapper.eq(WorkItem::getAssignedToId, assignedToId);
        }
        if (status != null) {
            wrapper.eq(WorkItem::getStatus, status);
        }
        return wrapper;
    }
}
