package com.propertyagent.server.identity.api;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.List;

/**
 * 业主账号公开查询服务（Spring Modulith 命名空间暴露，System Design §5.2 规则 1）。
 *
 * <p>property 模块经此接口查询业主账号摘要，不直查 owner_account 表；
 * 实现位于 identity 模块内部（application 层），本接口只暴露只读查询。</p>
 */
public interface OwnerAccountQueryService {

    /**
     * 批量查询账号摘要，返回 key=accountId 的映射；空集合返回空 Map。
     *
     * @param tenantId       租户 ID（调用方业务上下文）
     * @param ownerAccountIds 账号 ID 集合
     */
    Map<UUID, OwnerAccountBrief> findBriefs(UUID tenantId, Collection<UUID> ownerAccountIds);

    List<UUID> findAccountIdsByKeyword(UUID tenantId, String keyword);
}
