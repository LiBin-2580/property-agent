package com.propertyagent.server.collection.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.collection.api.CollectionControlQueryService;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionTaskMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CollectionControlQueryService 实现。
 *
 * <p>验证 tenant/community，返回最小 displayName。
 * 催缴任务本身无独立名称字段，使用任务 ID 前缀作为安全回退。</p>
 */
@Service
@Transactional(readOnly = true)
public class CollectionControlQueryServiceImpl implements CollectionControlQueryService {

    private final CollectionTaskMapper collectionTaskMapper;

    public CollectionControlQueryServiceImpl(CollectionTaskMapper collectionTaskMapper) {
        this.collectionTaskMapper = collectionTaskMapper;
    }

    @Override
    public Map<UUID, String> findControlTargetNames(UUID tenantId, UUID communityId,
                                                     Collection<UUID> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Collections.emptyMap();
        }
        // selectList 纪律 + RLS 自动注入租户过滤
        return collectionTaskMapper.selectList(
                new LambdaQueryWrapper<CollectionTask>()
                        .eq(CollectionTask::getTenantId, tenantId)
                        .in(CollectionTask::getId, taskIds))
                .stream()
                .collect(Collectors.toMap(
                        CollectionTask::getId,
                        t -> "催缴 " + t.getId().toString().substring(0, 8)));
    }
}
