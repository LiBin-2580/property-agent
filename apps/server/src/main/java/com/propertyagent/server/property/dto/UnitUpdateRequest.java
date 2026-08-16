package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 更新房屋请求（契约 UnitUpdateRequest，FR-ADM-004）。
 */
public record UnitUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        @NotNull @DecimalMin("0.01") BigDecimal area,
        @Size(max = 256) String remark) {
}