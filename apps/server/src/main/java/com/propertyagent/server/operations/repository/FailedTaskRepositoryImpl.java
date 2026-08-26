package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.operations.domain.FailedTask;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * FailedTask Repository 实现（编码约定 §2.6，selectList 纪律）。
 */
@Repository
public class FailedTaskRepositoryImpl implements FailedTaskRepository {

    private final FailedTaskMapper failedTaskMapper;

    public FailedTaskRepositoryImpl(FailedTaskMapper failedTaskMapper) {
        this.failedTaskMapper = failedTaskMapper;
    }

    @Override
    public void insert(FailedTask failedTask) {
        failedTaskMapper.insert(failedTask);
    }

    @Override
    public Optional<FailedTask> findByTaskId(UUID tenantId, UUID taskId) {
        LambdaQueryWrapper<FailedTask> wrapper = new LambdaQueryWrapper<FailedTask>()
                .eq(FailedTask::getTenantId, tenantId)
                .eq(FailedTask::getTaskId, taskId);
        return failedTaskMapper.selectList(wrapper).stream().findFirst();
    }
}
