package com.propertyagent.server.collection.api;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * 催缴控制查询服务（@NamedInterface，供 AgentControl 管理列表组装 scopeName）。
 *
 * <p>验证 tenant/community，只返回最小 displayName；
 * 由 collection 模块内部 Repository 实现，agentbridge 不直查 collection_task。</p>
 */
public interface CollectionControlQueryService {

    /**
     * 批量查询催缴任务摘要，返回 key=taskId 的映射。
     */
    Map<UUID, String> findControlTargetNames(UUID tenantId, UUID communityId, Collection<UUID> taskIds);
}
