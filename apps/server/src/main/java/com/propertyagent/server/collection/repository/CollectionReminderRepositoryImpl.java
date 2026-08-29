package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.collection.domain.CollectionReminder;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class CollectionReminderRepositoryImpl implements CollectionReminderRepository {

    private final CollectionReminderMapper mapper;

    public CollectionReminderRepositoryImpl(CollectionReminderMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<CollectionReminder> findByTaskId(UUID tenantId, UUID taskId) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                .eq(CollectionReminder::getTenantId, tenantId)
                .eq(CollectionReminder::getTaskId, taskId)
                .orderByAsc(CollectionReminder::getStage));
    }

    @Override
    public Optional<CollectionReminder> findByTaskIdAndStage(UUID tenantId, UUID taskId, int stage) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                        .eq(CollectionReminder::getTenantId, tenantId)
                        .eq(CollectionReminder::getTaskId, taskId)
                        .eq(CollectionReminder::getStage, stage)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public void insert(CollectionReminder reminder) {
        mapper.insert(reminder);
    }

    @Override
    public int update(CollectionReminder reminder) {
        return mapper.updateById(reminder);
    }

    @Override
    public Optional<CollectionReminder> findByBusinessKey(UUID tenantId, String businessKey) {
        return mapper.selectList(new LambdaQueryWrapper<CollectionReminder>()
                        .eq(CollectionReminder::getTenantId, tenantId)
                        .eq(CollectionReminder::getBusinessKey, businessKey)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }
}
