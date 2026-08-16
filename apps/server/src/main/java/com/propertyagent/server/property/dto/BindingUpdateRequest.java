package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 变更绑定请求（契约 BindingUpdateRequest，FR-ADM-010，AC-028）。
 */
public record BindingUpdateRequest(
        @NotNull Boolean isPrimaryPayer) {
}