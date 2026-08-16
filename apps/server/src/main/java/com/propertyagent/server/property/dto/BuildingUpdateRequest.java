package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 更新楼栋请求（契约 BuildingUpdateRequest，FR-ADM-004）。
 */
public record BuildingUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        @Size(max = 32) String code) {
}