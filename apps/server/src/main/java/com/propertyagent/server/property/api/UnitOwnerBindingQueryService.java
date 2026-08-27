package com.propertyagent.server.property.api;

import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;

/**
 * 房屋与业主绑定关系跨模块查询（@NamedInterface，供 workorder 校验 unit 存在性与业主绑定范围）。
 *
 * <p>workorder 模块经此接口校验：
 * <ul>
 *   <li>unit 是否属于当前 tenant/community（管理端创建工单）</li>
 *   <li>业主账号是否绑定指定 unit（业主端创建工单）</li>
 *   <li>业主账号绑定的所有 unit 列表（业主端列表筛选）</li>
 * </ul>
 * 不直接访问 property 内部 Mapper/Repository（System Design §5.2 规则 1）。</p>
 */
public interface UnitOwnerBindingQueryService {

    /**
     * 校验 unit 是否属于当前 tenant（存在性检查）。
     *
     * @return unitId（原样返回），不存在时 empty
     */
    Optional<UUID> findUnitInTenant(UUID tenantId, UUID unitId);

    /**
     * 校验 ownerAccount 是否绑定指定 unit。
     */
    boolean isBound(UUID tenantId, UUID ownerAccountId, UUID unitId);

    /**
     * 查询业主绑定的所有有效 unit ID 列表（effective_to IS NULL）。
     */
    List<UUID> listBoundUnitIds(UUID tenantId, UUID ownerAccountId);

    /** 返回房屋当前有效绑定的业主账号，供跨模块响应组装。 */
    List<UUID> listBoundOwnerAccountIds(UUID tenantId, UUID unitId);

    List<UUID> listUnitIdsByOwnerAccountIds(UUID tenantId, List<UUID> ownerAccountIds);

    Map<UUID, UUID> listPrimaryOwnerAccountIdsByUnitIds(UUID tenantId, List<UUID> unitIds);
}
