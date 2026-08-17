package com.propertyagent.server.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * 创建业主账号请求（契约 OwnerAccountCreateRequest，FR-ADM-006）。
 *
 * <p>contactId 必须存在且同 Tenant（404，假设 7）；phone 为登录标识 Tenant 内唯一
 * （409 DUPLICATE_KEY）；password 契约限长 8~128，初始密码由管理员设置。</p>
 */
public record OwnerAccountCreateRequest(
        @NotNull
        UUID contactId,
        @NotBlank
        @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不正确")
        String phone,
        @NotBlank
        @Size(min = 8, max = 128)
        String password) {
}
