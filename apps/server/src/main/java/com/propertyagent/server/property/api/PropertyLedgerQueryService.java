package com.propertyagent.server.property.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 台账公开查询服务（Spring Modulith 命名空间暴露，P003-M2-3 假设 3）。
 *
 * <p>importjob 校验/确认经此接口查询台账（楼栋/房屋/联系人），
 * 不直查 property 内部表与仓库（System Design §5.2 规则 1）；
 * 所有查询均为租户内（调用方传入 tenantId，RLS 之外显式双保险）。</p>
 */
public interface PropertyLedgerQueryService {

    /** 按名称精确查找楼栋（导入唯一匹配键，P003-M2-3 假设 1）。 */
    Optional<PropertyLedgerBriefs.BuildingBrief> findBuildingByName(UUID tenantId, String name);

    /** 按编码查找楼栋（校验编码冲突：编码是更新字段，不得与其他楼栋重复）。 */
    Optional<PropertyLedgerBriefs.BuildingBrief> findBuildingByCode(UUID tenantId, String code);

    /** 按编号查找房屋（Community 内编号唯一性校验与确认 upsert）。 */
    Optional<PropertyLedgerBriefs.UnitBrief> findUnitByCode(UUID tenantId, String unitNo);

    /** 按手机号查找联系人（联系人可多房屋复用，P003-M2-3 假设 2 粒度区分）。 */
    Optional<PropertyLedgerBriefs.ContactBrief> findContactByPhone(UUID tenantId, String phone);
}