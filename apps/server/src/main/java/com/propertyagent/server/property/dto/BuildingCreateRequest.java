package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建楼栋请求（契约 BuildingCreateRequest，FR-ADM-004）。
 */
public record BuildingCreateRequest(
        @NotBlank @Size(max = 64) String name,
        @Size(max = 32) String code) {
}