package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 更新业主联系人请求（契约 OwnerContactUpdateRequest，FR-ADM-005）。
 *
 * <p>契约无 unitIds 字段：关联仅在创建时建立（P003-M2-2 假设 3，缺口已登记）。</p>
 */
public record OwnerContactUpdateRequest(
        @NotBlank @Size(max = 64) String name,
        @Pattern(regexp = "^1[3-9]\\d{9}$") String phone) {
}