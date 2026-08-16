package com.propertyagent.server.property.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * 台账公开查询 DTO（property.api 命名空间，P003-M2-3 假设 3）。
 *
 * <p>只读 record，跨模块（importjob 校验/确认）经
 * {@link PropertyLedgerQueryService} 获取；不暴露内部 DO 与仓库。</p>
 */
public final class PropertyLedgerBriefs {

    private PropertyLedgerBriefs() {
    }

    /** 楼栋摘要（含编码：校验后确认时按名称匹配 upsert 并更新编码，P003-M2-3 假设 1）。 */
    public record BuildingBrief(UUID id, String name, String code) {
    }

    /** 房屋摘要（校验：Community 内编号唯一性；确认：房屋 upsert）。 */
    public record UnitBrief(UUID id, UUID buildingId, String unitNo) {
    }

    /** 联系人摘要（校验：手机号粒度区分联系人 vs 账号，P003-M2-3 假设 2）。 */
    public record ContactBrief(UUID id, String name, String phone) {
    }
}