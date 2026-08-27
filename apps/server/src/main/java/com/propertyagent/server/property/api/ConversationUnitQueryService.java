package com.propertyagent.server.property.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 房屋公开查询服务（Spring Modulith 命名空间暴露，P004-M3-2 假设 1）。
 *
 * <p>customerservice 关键词三段并集的房屋段与列表展示房屋名经此接口查询
 * （不直查 property 内部表，System Design §5.2 规则 1）；租户内查询，
 * RLS 之外显式双保险。</p>
 */
public interface ConversationUnitQueryService {

    record UnitLocationSummary(String communityAddress, String buildingName, String unitName) { }

    /** 按房屋名称关键词模糊匹配返回房屋 ID（对话关键词房屋段）。 */
    List<UUID> findUnitIdsByUnitNameKeyword(UUID tenantId, String keyword);

    /** 批量返回房屋名称（对话列表/详情展示组装，缺失房屋跳过）。 */
    Map<UUID, String> findUnitNames(UUID tenantId, List<UUID> unitIds);

    List<UUID> findUnitIdsByBuildingId(UUID tenantId, UUID buildingId);

    UnitLocationSummary findUnitLocation(UUID tenantId, UUID communityId, UUID unitId);
}
