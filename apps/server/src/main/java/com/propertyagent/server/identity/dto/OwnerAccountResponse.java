package com.propertyagent.server.identity.dto;

import java.util.List;
import java.util.UUID;

/**
 * 业主账号响应（契约 OwnerAccountResponse，FR-ADM-006）。
 *
 * <p>units 为契约结构（BindingResponse 语义），但 identity 模块不依赖 property 的
 * BindingResponse（避免模块循环依赖，System Design §5.2）；M2-2 只读阶段恒返回空列表，
 * 绑定信息接线由 M2-4 收口（P003-M2-2 假设 2）。</p>
 */
public record OwnerAccountResponse(
        UUID id,
        UUID contactId,
        String contactName,
        String phone,
        String status,
        List<OwnerAccountBindingItem> units,
        String version) {

    /** 契约 BindingResponse 的 identity 侧独立结构（M2-2 恒为空）。 */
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