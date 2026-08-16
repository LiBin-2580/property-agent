package com.propertyagent.server.property.dto;

import java.util.List;
import java.util.UUID;

/**
 * 业主联系人响应（契约 OwnerContactResponse，FR-ADM-005）。
 */
public record OwnerContactResponse(
        UUID id,
        String name,
        String phone,
        List<OwnerContactUnitItem> units,
        String version) {

    /** 联系人关联房屋（契约 OwnerContactResponse.units 项）。 */
    public record OwnerContactUnitItem(
            UUID unitId,
            String unitName) {
    }
}