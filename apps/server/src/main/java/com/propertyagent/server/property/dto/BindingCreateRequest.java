package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * 绑定业主账号到房屋请求（契约 BindingCreateRequest，FR-ADM-010）。
 *
 * <p>isPrimaryPayer=true 时原责任人自动结束生效（INV-003，保留历史）。</p>
 */
public record BindingCreateRequest(
        @NotNull UUID ownerAccountId,
        @NotNull Boolean isPrimaryPayer) {
}