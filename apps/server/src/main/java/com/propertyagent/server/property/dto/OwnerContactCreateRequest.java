package com.propertyagent.server.property.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 新建业主联系人请求（契约 OwnerContactCreateRequest，FR-ADM-005）。
 *
 * <p>unitIds 建立联系人↔房屋关联（仅在创建时，假设 3）。</p>
 */
public record OwnerContactCreateRequest(
        @NotBlank @Size(max = 64) String name,
        @NotBlank @Pattern(regexp = "^1[3-9]\\d{9}$") String phone,
        List<UUID> unitIds) {
}