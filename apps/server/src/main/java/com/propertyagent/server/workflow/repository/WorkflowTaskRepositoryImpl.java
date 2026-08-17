package com.propertyagent.server.workflow.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 异步任务仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>领取用原生 SQL（FOR UPDATE SKIP LOCKED，见 Mapper）；领取与置 RUNNING
 * 必须在同一事务内（否则行锁随 SELECT 语句提交立即释放，并发 Worker 可重复
 * 领取同一任务，P003-M2-3 发现 6）；其余查询一律 selectList（P003 §12
 * 发现 1：selectOne 不触发 TenantSqlInterceptor）。</p>
 */
@Repository
public class WorkflowTaskRepositoryImpl implements WorkflowTaskRepository {

    private final WorkflowTaskMapper taskMapper;

    public WorkflowTaskRepositoryImpl(WorkflowTaskMapper taskMapper) {
        this.taskMapper = taskMapper;
    }

    @Override
    public Optional<WorkflowTask> findById(UUID taskId) {
        return taskMapper.selectList(new LambdaQueryWrapper<WorkflowTask>()
                        .eq(WorkflowTask::getId, taskId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    @Transactional
    public List<WorkflowTask> claim(int limit, Instant now, Instant leaseEnd) {
        List<WorkflowTask> claimed = new ArrayList<>();
        // SELECT FOR UPDATE SKIP LOCKED：事务内锁住候选行
        for (WorkflowTask task : taskMapper.claimBatch(now, leaseEnd, limit)) {
            // 置 RUNNING 带前置条件：并发 Worker 已领走（PENDING 消失或租约未过期）时 0 行
            int updated = taskMapper.markRunning(task.getId(), now, leaseEnd);
            if (updated == 1) {
                task.setStatus(WorkflowTask.STATUS_RUNNING);
                task.setLeaseUntil(leaseEnd);
                claimed.add(task);
            }
        }
        return claimed;
    }

    @Override
    public void insert(WorkflowTask task) {
        taskMapper.insert(task);
    }

    @Override
    public int markSucceeded(UUID taskId, Instant now) {
        return taskMapper.update(null, new LambdaUpdateWrapper<WorkflowTask>()
                .eq(WorkflowTask::getId, taskId)
                .eq(WorkflowTask::getStatus, WorkflowTask.STATUS_RUNNING)
                .set(WorkflowTask::getStatus, WorkflowTask.STATUS_SUCCEEDED)
                .set(WorkflowTask::getCompletedAt, now)
                .set(WorkflowTask::getUpdatedAt, now));
    }

    @Override
    public int markFailed(UUID taskId, String error, Instant now) {
        return taskMapper.update(null, new LambdaUpdateWrapper<WorkflowTask>()
                .eq(WorkflowTask::getId, taskId)
                .eq(WorkflowTask::getStatus, WorkflowTask.STATUS_RUNNING)
                .set(WorkflowTask::getStatus, WorkflowTask.STATUS_FAILED)
                .set(WorkflowTask::getLastError, truncate(error))
                .set(WorkflowTask::getCompletedAt, now)
                .set(WorkflowTask::getUpdatedAt, now));
    }

    @Override
    public Optional<WorkflowTask> findByBusinessKey(String businessKey) {
        return taskMapper.selectList(new LambdaQueryWrapper<WorkflowTask>()
                        .eq(WorkflowTask::getBusinessKey, businessKey)
                        .orderByDesc(WorkflowTask::getCreatedAt)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 1000 ? s.substring(0, 1000) : s;
    }
}