package com.propertyagent.server.identity.dto;

import java.util.List;
import java.util.UUID;

/**
 * 业主账号响应（契约 OwnerAccountResponse，FR-ADM-006）。
 *
 * <p>units 为契约结构（BindingResponse 语义），但 identity 模块不依赖 property 的
 * BindingResponse（避免模块循环依赖，System Design §5.2）；绑定详情通过
 * {@code identity.api.OwnerUnitQueryService} 由 property 模块提供。</p>
 */
public record OwnerAccountResponse(
        UUID id,
        UUID contactId,
        String contactName,
        String phone,
        String status,
        List<OwnerAccountBindingItem> units,
        String version) {

    /** 契约 BindingResponse 的 identity 侧独立结构。 */
    public record OwnerAccountBindingItem(
            UUID id,
            UUID unitId,
            String unitName,
            UUID ownerAccountId,
            String ownerName,
            Boolean isPrimaryPayer,
            String effectiveFrom,
            String effectiveTo,
            String version) {
    }
}
