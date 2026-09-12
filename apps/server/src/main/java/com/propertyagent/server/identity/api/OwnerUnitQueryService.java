package com.propertyagent.server.identity.api;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 业主房屋查询契约（依赖倒置：身份域消费、物业域实现，P003-M2-4 假设 3）。
 *
 * <p>身份域在组装业主首页摘要（PAGE-OWN-001，契约 OwnerMeResponse.units）时需要
 * 当前有效绑定房屋；该数据属 property 模块。为避免 identity 与 property 互为依赖
 * （Modulith 无环规则），将查询契约定义在本接口中，由 property 模块实现
 * （{@code property.application.OwnerUnitQueryServiceImpl}），
 * 与 {@link OwnerAccountQueryService} 方向相反但同为单向。所有查询均为租户内
 * （调用方传入 tenantId，RLS 之外显式双保险）。</p>
 */
public interface OwnerUnitQueryService {

    /** 当前有效绑定房屋（effective_to IS NULL），组装 OwnerMeResponse.units。 */
    List<BoundUnit> listBoundUnits(UUID tenantId, UUID ownerAccountId);

    /** 批量查询一页账号的当前有效绑定，避免账号列表逐行查询。 */
    Map<UUID, List<BoundUnit>> listBoundUnitsByOwnerAccountIds(
            UUID tenantId, Collection<UUID> ownerAccountIds);

    /** 当前有效绑定详情；OwnerMeResponse 使用房屋摘要，OwnerAccountResponse 使用完整绑定字段。 */
    record BoundUnit(UUID bindingId, UUID unitId, String unitName, boolean isPrimaryPayer,
                     LocalDate effectiveFrom, LocalDate effectiveTo, long version) {
    }
}
