package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.domain.WorkItem;
import org.springframework.stereotype.Repository;

import java.util.Optional;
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
        return workItemMapper.insertIfAbsent(workItem.getId(), workItem.getTenantId(), workItem.getCommunityId(), workItem.getType(), workItem.getStatus(), workItem.getObjectId(), workItem.getSummary(), workItem.getAssignedToId(), workItem.getBusinessKey(), workItem.getCreatedAt(), workItem.getUpdatedAt());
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
}
