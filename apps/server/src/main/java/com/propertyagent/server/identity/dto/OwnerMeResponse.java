package com.propertyagent.server.identity.dto;

import java.util.List;
import java.util.UUID;

/**
 * 业主当前身份信息（契约 OwnerMeResponse，PAGE-AUTH-002 / PAGE-OWN-001）。
 *
 * <p>name 为联系人姓名（owner_contact.name，经 findBriefs 组装，假设 11：
 * 联系人缺失时返回脱敏手机号）；units 为契约内联对象数组（无独立 schema，
 * BR-023：isPrimaryPayer 标记当前主要缴费责任人），按契约字段手写、api-client 生成类型为准。</p>
 */
public record OwnerMeResponse(
        UUID ownerAccountId,
        String name,
        String phone,
        List<Unit> units) {

    /** 契约 OwnerMeResponse.units 内联元素（BR-023，PAGE-OWN-001 房屋摘要）。 */
    public record Unit(UUID unitId, String unitName, boolean isPrimaryPayer) {
    }
}
