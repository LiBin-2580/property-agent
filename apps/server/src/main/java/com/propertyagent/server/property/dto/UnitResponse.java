package com.propertyagent.server.property.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * 房屋响应（契约 UnitResponse，FR-ADM-004）。
 *
 * <p>version 为契约 string 类型（乐观锁）。</p>
 */
public record UnitResponse(
        UUID id,
        UUID buildingId,
        String buildingName,
        String name,
        BigDecimal area,
        String remark,
        String version) {
}